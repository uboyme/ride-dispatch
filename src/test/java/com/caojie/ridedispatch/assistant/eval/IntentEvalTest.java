package com.caojie.ridedispatch.assistant.eval;

import com.caojie.ridedispatch.assistant.amap.Place;
import com.caojie.ridedispatch.assistant.intent.IntentExtractor;
import com.caojie.ridedispatch.assistant.intent.RideIntent;
import com.caojie.ridedispatch.assistant.session.Session;
import com.caojie.ridedispatch.assistant.session.Slot;
import com.caojie.ridedispatch.assistant.trace.TraceRecorder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.toList;

// 意图理解评测：读 eval/intent-cases.json，每条用例调 RUNS 次模型，按场景统计准确率，
// 打印一份能直接贴进 BENCHMARK 的报告；每次调用也写进 assistant_trace（source = EVAL），以后可以按版本对比。
// 它是评测不是单元测试：准确率低不会让测试失败。会花钱、要几分钟，所以默认不跑，
// 要跑时在这个测试的运行配置里加环境变量 RUN_EVAL=true。
// 复查某几条：再加 EVAL_CASES=half-04,multi-06（只跑这几条）和 EVAL_RUNS=20（每条跑 20 次），把出错率测准
// 评测关掉每日模型调用上限：一次评测几百次调用，和本地平时的体验共用一个计数器，
// 撞上上限的话后面的用例全部返回 50304，会被算成"答错"，报告就失真了
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "ride-dispatch.rate-limit.daily-llm-calls=0")
@EnabledIfEnvironmentVariable(named = "RUN_EVAL", matches = "true")
class IntentEvalTest {

    // 默认每条跑 3 次：同一句话模型可能这次对、下次错，跑一次分不出"稳定对"和"碰巧对"。
    // 3 次也只是粗筛（出错率 50% 的用例有 1/8 的概率 3 次全对），可疑的用例用 EVAL_RUNS 加大次数复查
    private static final int RUNS = intEnv("EVAL_RUNS", 3);
    // qwen-plus 原价（元/百万 token，2026-12 查阅百炼价格页），只用来估算成本
    private static final double INPUT_PRICE = 0.8;
    private static final double OUTPUT_PRICE = 2.0;

    @Autowired private IntentExtractor extractor;
    @Autowired private TraceRecorder recorder;
    @Autowired private JsonMapper json;

    // 一条用例。expect 里写了的字段才检查：写成 null 表示"必须为空"，不写表示"不检查"
    record EvalCase(String id, String category, String text, State state, JsonNode expect) {}

    // 用例开始时的对话状态，地点写成 "名称|区"。不写 state 就是一次新对话
    record State(String from, String to, String asking, String choosingFor, List<String> choices) {}

    // 一次调用的结果。actual 为空表示调用本身失败了（超时、限流），不是理解错了
    record Run(EvalCase c, RideIntent actual, List<String> problems, long ms, Integer in, Integer out) {
        boolean pass() { return problems.isEmpty(); }
    }

    @Test
    void evaluate() throws IOException {
        List<EvalCase> cases = filter(load(), System.getenv("EVAL_CASES"));
        // 评测运行的 id：带上提示词版本和时间，写进 trace 的 session_id，同一次运行的记录挂在一起
        String runId = IntentExtractor.PROMPT_VERSION + "-"
                + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmm"));

        List<Run> runs = new ArrayList<>();
        for (EvalCase c : cases) {
            for (int i = 0; i < RUNS; i++) {
                runs.add(runOnce(runId, c));
            }
        }
        System.out.println(report(runId, cases, runs));
    }

    private Run runOnce(String runId, EvalCase c) {
        try {
            IntentExtractor.Extraction e = extractor.extract(c.text(), session(c.state()));
            List<String> problems = check(c.expect(), e.intent());
            recorder.recordEval(runId, c.id(), c.text(), e, problems.isEmpty());
            return new Run(c, e.intent(), problems, e.modelMs(), e.promptTokens(), e.completionTokens());
        } catch (Exception ex) {
            // 调用失败也算没通过，但原因单独写明，不和"理解错了"混在一起
            return new Run(c, null, List.of("调用失败：" + ex.getClass().getSimpleName()), 0, null, null);
        }
    }

    // 逐个字段对比期望和实际，返回不符合的地方；空列表表示通过
    static List<String> check(JsonNode expect, RideIntent a) {
        List<String> problems = new ArrayList<>();
        if (expect.has("intent") && !expect.get("intent").asString().equals(String.valueOf(a.intent()))) {
            problems.add("意图应为 " + expect.get("intent").asString() + "，实际 " + a.intent());
        }
        checkPlace(problems, expect, "from", a.from());
        checkPlace(problems, expect, "to", a.to());
        if (expect.has("choice")) {
            Integer want = expect.get("choice").isNull() ? null : expect.get("choice").asInt();
            if (!Objects.equals(want, a.choice())) {
                problems.add("choice 应为 " + want + "，实际 " + a.choice());
            }
        }
        if (expect.has("departLater") && expect.get("departLater").asBoolean() != a.departLater()) {
            problems.add("departLater 应为 " + expect.get("departLater").asBoolean() + "，实际 " + a.departLater());
        }
        return problems;
    }

    // 地点：期望 null 时实际也必须为空；期望一个词时，实际包含这个词就算对。
    // 提示词要求"保留原话"，但模型偶尔会带上前后的字（"望京搜候"），后面还有高德兜底，只要原词在就不影响结果
    private static void checkPlace(List<String> problems, JsonNode expect, String field, String actual) {
        if (!expect.has(field)) return;
        JsonNode want = expect.get(field);
        if (want.isNull()) {
            if (actual != null && !actual.isBlank()) {
                problems.add(field + " 应为空，实际 " + actual);
            }
        } else if (actual == null || !actual.replace(" ", "").contains(want.asString())) {
            problems.add(field + " 应包含 " + want.asString() + "，实际 " + actual);
        }
    }

    // 按用例描述搭出对话状态，用的是和线上同一套 Session 方法
    private static Session session(State st) {
        Session s = Session.empty();
        if (st == null) return s;
        if (st.from() != null) s = s.withFrom(toPlace(st.from()));
        if (st.to() != null) s = s.withTo(toPlace(st.to()));
        if (st.choosingFor() != null) {
            s = s.askChoice(Slot.valueOf(st.choosingFor()),
                    st.choices().stream().map(IntentEvalTest::toPlace).toList());
        }
        if (st.asking() != null) s = s.asking(Slot.valueOf(st.asking()));
        return s;
    }

    // "王府井步行街|东城区" → Place。模型只看名称和区，坐标填 0
    private static Place toPlace(String s) {
        String[] parts = s.split("\\|");
        return new Place(parts[0], parts.length > 1 ? parts[1] : "", 0, 0);
    }

    // EVAL_CASES 没设就跑全部；设了就只跑列出的那几条
    private static List<EvalCase> filter(List<EvalCase> all, String ids) {
        if (ids == null || ids.isBlank()) return all;
        List<String> wanted = List.of(ids.replace(" ", "").split(","));
        return all.stream().filter(c -> wanted.contains(c.id())).toList();
    }

    private static int intEnv(String name, int defaultValue) {
        String v = System.getenv(name);
        return v == null || v.isBlank() ? defaultValue : Integer.parseInt(v.trim());
    }

    private List<EvalCase> load() throws IOException {
        try (InputStream in = new ClassPathResource("eval/intent-cases.json").getInputStream()) {
            return json.readValue(in, new TypeReference<List<EvalCase>>() {});
        }
    }

    // ---------------- 报告：Markdown，直接贴进 BENCHMARK ----------------

    private static String report(String runId, List<EvalCase> cases, List<Run> runs) {
        StringBuilder sb = new StringBuilder();
        long passed = runs.stream().filter(Run::pass).count();
        sb.append("\n## 意图评测 ").append(runId).append("\n\n");
        sb.append(String.format("用例 %d 条 × 每条 %d 次 = %d 次调用。**总准确率 %d / %d = %.1f%%**%n%n",
                cases.size(), RUNS, runs.size(), passed, runs.size(), 100.0 * passed / runs.size()));

        // 每条用例：稳定对 / 时对时错 / 稳定错。"时对时错"最值得看，它说明提示词对这类说法没有把握
        Map<String, List<Run>> byCase = runs.stream()
                .collect(groupingBy(r -> r.c().id(), LinkedHashMap::new, toList()));
        int stable = 0, flaky = 0, wrong = 0;
        for (List<Run> rs : byCase.values()) {
            long ok = rs.stream().filter(Run::pass).count();
            if (ok == rs.size()) stable++;
            else if (ok == 0) wrong++;
            else flaky++;
        }
        sb.append("| 稳定对 | 时对时错 | 稳定错 |\n|---|---|---|\n");
        sb.append(String.format("| %d | %d | %d |%n%n", stable, flaky, wrong));

        // 按场景：看是哪一类说法拖了后腿
        sb.append("| 场景 | 用例数 | 通过 / 调用 | 准确率 |\n|---|---|---|---|\n");
        Map<String, List<Run>> byCategory = runs.stream()
                .collect(groupingBy(r -> r.c().category(), LinkedHashMap::new, toList()));
        byCategory.forEach((category, rs) -> {
            long ok = rs.stream().filter(Run::pass).count();
            sb.append(String.format("| %s | %d | %d / %d | %.0f%% |%n",
                    category, rs.size() / RUNS, ok, rs.size(), 100.0 * ok / rs.size()));
        });

        // 耗时和成本：只算调用成功的
        List<Run> called = runs.stream().filter(r -> r.actual() != null).toList();
        long[] ms = called.stream().mapToLong(Run::ms).sorted().toArray();
        double in = called.stream().filter(r -> r.in() != null).mapToInt(Run::in).average().orElse(0);
        double out = called.stream().filter(r -> r.out() != null).mapToInt(Run::out).average().orElse(0);
        double cost = (in * INPUT_PRICE + out * OUTPUT_PRICE) / 1_000_000;
        sb.append("\n| 模型耗时 P50 | P95 | 最大 | 平均输入 token | 平均输出 token | 每次约（元） |\n");
        sb.append("|---|---|---|---|---|---|\n");
        sb.append(String.format("| %d ms | %d ms | %d ms | %.0f | %.0f | %.5f |%n%n",
                percentile(ms, 50), percentile(ms, 95), ms.length == 0 ? 0 : ms[ms.length - 1], in, out, cost));

        // 没通过的：每条用例列一次，相同的问题只列一遍
        sb.append("### 没通过的\n\n");
        byCase.forEach((id, rs) -> {
            List<Run> bad = rs.stream().filter(r -> !r.pass()).toList();
            if (bad.isEmpty()) return;
            EvalCase c = rs.get(0).c();
            sb.append(String.format("- **%s**（%s）「%s」：%d / %d 次没通过%n",
                    id, c.category(), c.text(), bad.size(), rs.size()));
            bad.stream().map(r -> String.join("；", r.problems())).distinct()
                    .forEach(p -> sb.append("  - ").append(p).append('\n'));
        });
        if (stable == byCase.size()) {
            sb.append("全部稳定通过。\n");
        }
        return sb.toString();
    }

    // 最近秩法：P95 取排序后第 ceil(0.95 × n) 个
    private static long percentile(long[] sorted, int p) {
        if (sorted.length == 0) return 0;
        int index = (int) Math.ceil(p / 100.0 * sorted.length) - 1;
        return sorted[Math.max(0, index)];
    }
}
