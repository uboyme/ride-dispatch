package com.caojie.ridedispatch.assistant.trace;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.caojie.ridedispatch.assistant.AssistantReply;
import com.caojie.ridedispatch.assistant.intent.IntentExtractor;
import com.caojie.ridedispatch.entity.AssistantTrace;
import com.caojie.ridedispatch.mapper.AssistantTraceMapper;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

// 把一轮对话的记录写进 assistant_trace。异步写：不让乘客等写库；失败只打日志：记录不能影响对话
@Slf4j
@Component
public class TraceRecorder {

    private final AssistantTraceMapper mapper;
    private final JsonMapper json;

    // 单独一个单线程池，不和对话共用线程：写库再慢也只是记录排队，占不到对话的线程。
    // 队列满了（比如数据库卡住）就丢掉这条记录：宁可少一条记录，也不能让对话线程阻塞在这里
    private final ThreadPoolExecutor executor = new ThreadPoolExecutor(
            1, 1, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(1000),
            Thread.ofPlatform().name("trace-", 0).factory(),
            (task, pool) -> log.warn("trace 队列已满，丢弃一条记录"));

    public TraceRecorder(AssistantTraceMapper mapper, JsonMapper json) {
        this.mapper = mapper;
        this.json = json;
    }

    // 不会抛异常：这个方法在对话的 finally 里调用，finally 里抛出的异常会盖掉原本的返回值或异常
    public void record(TurnTrace t) {
        try {
            // 在当前线程把记录转成一行数据再交出去：交给别的线程的东西，最好之后不会再被修改
            submit(toRow(t));
        } catch (Exception e) {
            log.warn("生成 trace 失败 passengerId={}", t.getPassengerId(), e);
        }
    }

    // 这张确认卡下单了，在出卡的那一句上打个标记，看板算转化率用。
    // 不去订单表里数：线上已结束的订单 24 小时就删，一天前下的单会变成"没下单"。
    // 和 record 用同一个单线程队列：出卡那一句一定先写完，这里才更新，不会找不到
    public void markOrdered(long passengerId, String cardId) {
        executor.execute(() -> {
            try {
                // 带上 passenger_id 才能走索引，card_id 上没有索引
                mapper.update(null, new LambdaUpdateWrapper<AssistantTrace>()
                        .set(AssistantTrace::getOrdered, true)
                        .eq(AssistantTrace::getPassengerId, passengerId)
                        .eq(AssistantTrace::getCardId, cardId));
            } catch (Exception e) {
                log.warn("标记已下单失败 passengerId={}", passengerId, e);
            }
        });
    }

    // 评测的一次调用：只测"听懂"，没有代码的决定和回复，outcome 留空。
    // session_id 填这次评测运行的 id，同一次运行的记录挂在一起，不同运行之间可以对比
    public void recordEval(String runId, String caseId, String userText,
                           IntentExtractor.Extraction e, boolean pass) {
        try {
            AssistantTrace row = new AssistantTrace();
            row.setSessionId(runId);
            row.setPassengerId(0L);   // 评测没有真实乘客
            row.setSource("EVAL");
            row.setUserText(cut(userText, 200));
            fillModel(row, e);
            row.setTotalMs((int) e.modelMs());
            row.setEvalCase(caseId);
            row.setEvalPass(pass);
            submit(row);
        } catch (Exception ex) {
            log.warn("生成评测 trace 失败 case={}", caseId, ex);
        }
    }

    private void submit(AssistantTrace row) {
        executor.execute(() -> {
            try {
                mapper.insert(row);
            } catch (Exception e) {
                log.warn("写 trace 失败 passengerId={}", row.getPassengerId(), e);
            }
        });
    }

    private AssistantTrace toRow(TurnTrace t) {
        AssistantTrace row = new AssistantTrace();
        row.setSessionId(t.getSessionId());
        row.setPassengerId(t.getPassengerId());
        row.setSource("ONLINE");
        row.setUserText(cut(t.getUserText(), 200));
        row.setChoiceIndex(t.getChoiceIndex());

        if (t.getExtraction() != null) {
            fillModel(row, t.getExtraction());
        }

        // 查了什么、打回几次、用了多少 token，整个存成 JSON：排查时要一起看，不需要逐列查询
        row.setAgent(t.getAgent() == null ? null : json.writeValueAsString(t.getAgent()));

        row.setMapMs(t.getMapMs() == null ? null : t.getMapMs().intValue());
        row.setTotalMs((int) t.getTotalMs());
        row.setOutcome(t.getOutcome() == null ? null : t.getOutcome().name());

        AssistantReply reply = t.getReply();
        if (reply != null) {
            row.setReplyText(cut(reply.text(), 500));
            row.setCardId(reply.card() == null ? null : reply.card().id());
        }
        row.setErrorCode(t.getErrorCode());
        return row;
    }

    // 模型相关的几列：线上和评测共用
    private void fillModel(AssistantTrace row, IntentExtractor.Extraction e) {
        row.setPromptVersion(e.promptVersion());
        row.setModelInput(cut(e.modelInput(), 2000));
        row.setModelOutput(cut(json.writeValueAsString(e.intent()), 500));
        row.setModelMs((int) e.modelMs());
        row.setPromptTokens(e.promptTokens());
        row.setCompletionTokens(e.completionTokens());
    }

    // 超长就截断：MySQL 严格模式下超长会整行插入失败，这条记录就丢了
    private static String cut(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }

    // 应用关闭时，把队列里还没写的记录写完再走（最多等 5 秒）
    @PreDestroy
    void shutdown() throws InterruptedException {
        executor.shutdown();
        executor.awaitTermination(5, TimeUnit.SECONDS);
    }
}