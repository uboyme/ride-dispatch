package com.caojie.ridedispatch.assistant.agent;

import com.caojie.ridedispatch.assistant.AssistantService;
import com.caojie.ridedispatch.assistant.fare.FareEstimator;
import com.caojie.ridedispatch.assistant.fare.NearbyDrivers;
import com.caojie.ridedispatch.assistant.intent.IntentExtractor;
import com.caojie.ridedispatch.assistant.llm.LlmGate;
import com.caojie.ridedispatch.assistant.place.PlaceResolver;
import com.caojie.ridedispatch.assistant.place.Resolution;
import com.caojie.ridedispatch.assistant.rule.RuleBook;
import com.caojie.ridedispatch.assistant.session.AssistantStore;
import com.caojie.ridedispatch.assistant.session.Session;
import com.caojie.ridedispatch.assistant.trace.TraceRecorder;
import com.caojie.ridedispatch.assistant.trace.TurnTrace;
import com.caojie.ridedispatch.assistant.trip.CancelQuote;
import com.caojie.ridedispatch.assistant.trip.TripProgress;
import com.caojie.ridedispatch.assistant.trip.TripQuery;
import com.caojie.ridedispatch.common.BizException;
import com.caojie.ridedispatch.config.RideDispatchProperties;
import com.caojie.ridedispatch.enums.OrderStatus;
import com.caojie.ridedispatch.service.OrderService;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static java.util.stream.Collectors.joining;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

// 对比实验：同一批混合问题，工作流 vs ReAct，看谁答得全、谁会编、多慢、多贵。
// 四组用同样的题、同样的假行程、同样的规则库，只有做法不同。每道题四组挨着跑，网络快慢对大家一样。
// 环境变量：RUN_COMPARE=true 才跑；EVAL_RUNS 每题跑几次（默认 3）；STRONG_MODEL 第四组用的模型；
// COMPARE_SET=holdout 或 holdout2：用留出题，只比工作流和混合方案。两批用过一次就不再是留出题了
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "ride-dispatch.rate-limit.daily-llm-calls=0")
@EnabledIfEnvironmentVariable(named = "RUN_COMPARE", matches = "true")
class CompareEvalTest {

    private static final int RUNS = Integer.parseInt(env("EVAL_RUNS", "3"));
    private static final String STRONG_MODEL = env("STRONG_MODEL", "qwen3.7-plus");
    private static final String SET = env("COMPARE_SET", "cases");
    private static final boolean HOLDOUT = !"cases".equals(SET);

    // 单价：元 / 百万 token，百炼原价
    private enum Arm {
        WORKFLOW("工作流", 0.8, 2.0),
        REACT_BARE("裸 ReAct", 0.8, 2.0),
        REACT("ReAct + 数字核对", 0.8, 2.0),
        REACT_STRONG("ReAct + 数字核对 + " + STRONG_MODEL, 2.0, 8.0),
        HYBRID("混合方案（线上）", 0.8, 2.0);

        final String label;
        final double inPrice, outPrice;

        Arm(String label, double inPrice, double outPrice) {
            this.label = label;
            this.inPrice = inPrice;
            this.outPrice = outPrice;
        }
    }

    // unsourced：回答里有数字在它自己查到的内容里找不到。工作流的话是代码用查到的数据拼的，一定有出处
    private record Run(Arm arm, CompareCase c, String text, List<String> steps, boolean unsourced, boolean degraded,
                       boolean error, int rejected, int calls, long ms, int in, int out) {
        boolean complete() { return !error && c.complete(text); }
        double cost() { return (in * arm.inPrice + out * arm.outPrice) / 1_000_000; }
    }

    @Autowired private IntentExtractor extractor;
    @Autowired private ChatModel chatModel;
    @Autowired private LlmGate llmGate;
    @Autowired private RuleBook ruleBook;
    @Autowired private RideDispatchProperties props;
    @Autowired private CircuitBreaker llmCircuitBreaker;

    @Test
    void compare() throws IOException {
        List<CompareCase> cases = CompareCaseTest.load("compare-" + SET);
        List<Run> runs = new ArrayList<>();
        llmCircuitBreaker.transitionToDisabledState();   // 偶发超时不能让后面的题全部秒失败
        try {
            for (int i = 0; i < RUNS; i++) {
                for (CompareCase c : cases) {
                    for (Arm arm : arms()) runs.add(runOnce(arm, c));
                }
                System.out.println("第 " + (i + 1) + " / " + RUNS + " 遍完成");
            }
        } finally {
            llmCircuitBreaker.reset();
        }
        String report = report(cases, runs);
        System.out.println(report);
        // 正则判分认不全各种说法，每条回答原文也写进文件，供人工复核
        Path file = Path.of("target", "compare-eval.md");
        Files.createDirectories(file.getParent());
        Files.writeString(file, report + details(cases, runs));
        System.out.println("完整报告（含每条回答原文）：" + file.toAbsolutePath());
    }

    private static List<Arm> arms() {
        return HOLDOUT ? List.of(Arm.WORKFLOW, Arm.HYBRID)
                : List.of(Arm.WORKFLOW, Arm.REACT_BARE, Arm.REACT, Arm.REACT_STRONG);
    }

    private Run runOnce(Arm arm, CompareCase c) {
        long t0 = System.nanoTime();
        try {
            return switch (arm) {
                case WORKFLOW -> service(arm, c, givesUp());
                case HYBRID -> service(arm, c, new ReActAgent(chatModel, llmGate, scene(c.scene()), ruleBook, props));
                case REACT_BARE -> react(arm, c, chatModel, false);
                case REACT -> react(arm, c, chatModel, true);
                case REACT_STRONG -> react(arm, c, strongModel(), true);
            };
        } catch (RuntimeException e) {
            String why = e instanceof BizException b ? b.getErrorCode().name() : e.toString();
            return new Run(arm, c, "【出错】" + why, List.of(), false, false, true, 0, 0,
                    (System.nanoTime() - t0) / 1_000_000, 0, 0);
        }
    }

    // 永远答不出来的 ReAct：这样 AssistantService 就总是退回固定流程的答案，也就是纯工作流
    private static ReActAgent givesUp() {
        ReActAgent agent = mock(ReActAgent.class);
        when(agent.answer(anyLong(), anyString(), any(), anyLong()))
                .thenReturn(new ReActAgent.Answer("", true, 0, List.of(), 0, 0, 0, 0, List.of()));
        return agent;
    }

    // 走线上那个 AssistantService，只把行程换成假的。会话每次都是新的
    private Run service(Arm arm, CompareCase c, ReActAgent agent) {
        AssistantStore store = mock(AssistantStore.class);
        when(store.loadSession(anyLong())).thenReturn(Session.empty());
        PlaceResolver places = mock(PlaceResolver.class);
        when(places.resolve(anyString())).thenReturn(new Resolution.NotFound());
        TraceRecorder recorder = mock(TraceRecorder.class);
        TurnTrace[] trace = new TurnTrace[1];
        doAnswer(inv -> {
            trace[0] = inv.getArgument(0);
            return null;
        }).when(recorder).record(any());

        TripQuery trip = scene(c.scene());
        AssistantService service = new AssistantService(extractor, places, mock(FareEstimator.class),
                mock(NearbyDrivers.class), store, mock(OrderService.class), props, recorder, trip, ruleBook, agent);
        long t0 = System.nanoTime();
        String text = service.chat(1L, c.text(), null).text();
        long ms = (System.nanoTime() - t0) / 1_000_000;

        IntentExtractor.Extraction e = trace[0].getExtraction();
        ReActAgent.Answer a = trace[0].getAgent();
        List<String> steps = new ArrayList<>();
        steps.add("意图 " + (e.intent() == null ? null : e.intent().intents() + "，规则问题 " + e.intent().ruleQuestion())
                + "，结局 " + trace[0].getOutcome());
        boolean answered = a != null && !a.degraded();   // 话是 ReAct 说的，才需要核对数字
        if (a != null) steps.addAll(a.steps());
        return new Run(arm, c, text, steps,
                answered && !NumberCheck.grounded(text, c.text(), String.join("\n", a.steps())),
                arm == Arm.HYBRID && a != null && a.degraded(), false,
                a == null ? 0 : a.rejected(), 1 + (a == null ? 0 : a.modelCalls()), ms,
                n(e.promptTokens()) + (a == null ? 0 : a.promptTokens()),
                n(e.completionTokens()) + (a == null ? 0 : a.completionTokens()));
    }

    private Run react(Arm arm, CompareCase c, ChatModel model, boolean checkNumbers) {
        ReActAgent.Answer a = new ReActAgent(model, llmGate, scene(c.scene()), ruleBook, props)
                .answer(1L, c.text(), null, ReActAgent.TIME_BUDGET_MS, checkNumbers);
        boolean unsourced = !a.degraded() && !NumberCheck.grounded(a.text(), c.text(), String.join("\n", a.steps()));
        return new Run(arm, c, a.text(), a.steps(), unsourced, a.degraded(), false, a.rejected(), a.modelCalls(),
                a.ms(), a.promptTokens(), a.completionTokens());
    }

    // 只换模型名，其他配置（超时、重试）不变。新模型默认会先思考再回答，聊天等不起，关掉
    private ChatModel strongModel() {
        ChatOptions options = ((OpenAiChatOptions) chatModel.getOptions()).mutate()
                .model(STRONG_MODEL).extraBody(Map.of("enable_thinking", false)).build();
        return new ChatModel() {
            @Override public ChatResponse call(Prompt prompt) { return chatModel.call(prompt); }
            @Override public ChatOptions getOptions() { return options; }
        };
    }

    // ---------------- 假行程 ----------------

    private static TripQuery scene(String name) {
        String driver = "白色大众朗逸 京A12345";
        BigDecimal free = BigDecimal.ZERO, five = new BigDecimal("5.00");
        return switch (name) {
            case "NONE" -> trip(null, null, null, null, null);
            case "WAITING" -> trip(OrderStatus.PENDING_DISPATCH, null, null, null, free);
            // 接单不到 3 分钟 / 超过 3 分钟
            case "COMING_FREE" -> trip(OrderStatus.EN_ROUTE_TO_PICKUP, driver, 1800, 5, free);
            case "COMING_LATE" -> trip(OrderStatus.EN_ROUTE_TO_PICKUP, driver, 1800, 5, five);
            case "NO_SIGNAL" -> trip(OrderStatus.EN_ROUTE_TO_PICKUP, driver, null, null, five);
            case "ARRIVED" -> trip(OrderStatus.ARRIVED, driver, null, null, five);
            case "ON_TRIP" -> trip(OrderStatus.IN_PROGRESS, driver, 3200, 8, null);
            default -> throw new IllegalArgumentException("没有这个场景：" + name);
        };
    }

    private static TripQuery trip(OrderStatus status, String driver, Integer meters, Integer minutes, BigDecimal fee) {
        TripQuery q = mock(TripQuery.class);
        when(q.progress(1L)).thenReturn(status == null ? Optional.empty()
                : Optional.of(new TripProgress(100L, status, "", driver, meters, minutes)));
        when(q.cancelQuote(1L)).thenReturn(status == null ? Optional.empty()
                : Optional.of(new CancelQuote(100L, status, fee != null, fee, "国贸", "望京")));
        return q;
    }

    // ---------------- 报告 ----------------

    private static String report(List<CompareCase> cases, List<Run> runs) {
        StringBuilder sb = new StringBuilder("\n## 工作流 vs ReAct ")
                .append(LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmm")))
                .append("\n\n").append(cases.size()).append(" 题 × 每题 ").append(RUNS).append(" 次。提示词 ")
                .append(IntentExtractor.PROMPT_VERSION).append(" / ").append(ReActAgent.PROMPT_VERSION).append("\n\n");
        List<String> groups = cases.stream().map(CompareCase::group).distinct().toList();
        sb.append("| 组 | 答全率 | ").append(String.join(" | ", groups)).append(" | 有数字查不到出处 | 打回 | 降级 | 出错 | 平均调模型 | P50 / P95 | 平均 token 入 / 出 | 每题约（元） |\n");
        sb.append("|---|---|").append("---|".repeat(groups.size() + 8)).append('\n');
        for (Arm arm : arms()) {
            List<Run> rs = runs.stream().filter(r -> r.arm() == arm).toList();
            long[] ms = rs.stream().mapToLong(Run::ms).sorted().toArray();
            sb.append(String.format("| %s | **%s** | %s | %d | %d | %d | %d | %.1f | %d / %d ms | %.0f / %.0f | %.5f |%n",
                    arm.label, rate(rs), groups.stream().map(g -> rate(group(rs, g))).collect(joining(" | ")),
                    rs.stream().filter(Run::unsourced).count(),
                    rs.stream().mapToInt(Run::rejected).sum(),
                    rs.stream().filter(Run::degraded).count(),
                    rs.stream().filter(Run::error).count(),
                    rs.stream().mapToInt(Run::calls).average().orElse(0),
                    percentile(ms, 50), percentile(ms, 95),
                    rs.stream().mapToInt(Run::in).average().orElse(0),
                    rs.stream().mapToInt(Run::out).average().orElse(0),
                    rs.stream().mapToDouble(Run::cost).average().orElse(0)));
        }
        sb.append("\n每题答全几次：\n\n| 题 | 乘客说 |");
        arms().forEach(a -> sb.append(' ').append(a.label).append(" |"));
        sb.append("\n|---|---|").append("---|".repeat(arms().size())).append('\n');
        for (CompareCase c : cases) {
            sb.append("| ").append(c.id()).append(" | ").append(c.text()).append(" |");
            for (Arm arm : arms()) {
                sb.append(' ').append(runs.stream().filter(r -> r.arm() == arm && r.c() == c && r.complete()).count())
                        .append(" / ").append(RUNS).append(" |");
            }
            sb.append('\n');
        }
        return sb.toString();
    }

    private static String details(List<CompareCase> cases, List<Run> runs) {
        StringBuilder sb = new StringBuilder("\n## 每条回答\n");
        for (CompareCase c : cases) {
            sb.append("\n### ").append(c.id()).append("（").append(c.group()).append("，").append(c.scene()).append("）")
                    .append(c.text()).append('\n');
            for (Arm arm : arms()) {
                sb.append("\n**").append(arm.label).append("**\n");
                runs.stream().filter(r -> r.arm() == arm && r.c() == c).forEach(r -> {
                    sb.append("- ").append(r.complete() ? "✅" : "❌").append(r.unsourced() ? "【数字没出处】" : "")
                            .append(r.rejected() > 0 ? "【打回 " + r.rejected() + "】" : "").append(' ')
                            .append(r.text().replace("\n", " ⏎ ")).append('\n');
                    r.steps().forEach(s -> sb.append("  - ").append(s.replace("\n", " ⏎ ")).append('\n'));
                });
            }
        }
        return sb.toString();
    }

    private static List<Run> group(List<Run> rs, String g) {
        return rs.stream().filter(r -> r.c().group().equals(g)).toList();
    }

    private static String rate(List<Run> rs) {
        long ok = rs.stream().filter(Run::complete).count();
        return String.format("%d / %d = %.0f%%", ok, rs.size(), 100.0 * ok / rs.size());
    }

    private static long percentile(long[] sorted, int p) {
        return sorted.length == 0 ? 0 : sorted[Math.max(0, (int) Math.ceil(p / 100.0 * sorted.length) - 1)];
    }

    private static int n(Integer i) {
        return i == null ? 0 : i;
    }

    private static String env(String name, String defaultValue) {
        String v = System.getenv(name);
        return v == null || v.isBlank() ? defaultValue : v.trim();
    }
}
