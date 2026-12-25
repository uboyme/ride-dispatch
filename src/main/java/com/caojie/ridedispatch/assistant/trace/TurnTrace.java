package com.caojie.ridedispatch.assistant.trace;

import com.caojie.ridedispatch.assistant.AssistantReply;
import com.caojie.ridedispatch.assistant.intent.IntentExtractor;
import com.caojie.ridedispatch.assistant.agent.ReActAgent;
import lombok.Getter;

// 一轮对话的记录：处理过程中各步往里填，结束后交给 TraceRecorder 写库。
// 每轮 new 一个、当参数一路传下去。和 ChatProgress 一样不能放在单例的字段里，否则多个乘客同时说话会串
@Getter
public class TurnTrace {
    private final long passengerId;
    private final String userText;
    private final Integer choiceIndex;
    private final long startNanos = System.nanoTime();

    private String sessionId;
    private IntentExtractor.Extraction extraction;   // 这一轮调了模型才有
    private Long mapMs;                              // 这一轮查了高德才有
    private TraceOutcome outcome;
    private AssistantReply reply;
    private Integer errorCode;
    private long totalMs;
    private ReActAgent.Answer agent;                 // 这一轮走了 ReAct 才有

    public TurnTrace(long passengerId, String userText, Integer choiceIndex) {
        this.passengerId = passengerId;
        this.userText = userText;
        this.choiceIndex = choiceIndex;
    }

    public void session(String sessionId) { this.sessionId = sessionId; }

    public void model(IntentExtractor.Extraction e) { this.extraction = e; }

    // 一轮可能查两次地点（起点和终点），耗时累加
    public void addMapMs(long ms) { mapMs = (mapMs == null ? 0 : mapMs) + ms; }

    public void finish(TraceOutcome outcome, AssistantReply reply) {
        this.outcome = outcome;
        this.reply = reply;
        this.totalMs = msSince(startNanos);
    }

    public void fail(int errorCode) {
        this.outcome = TraceOutcome.ERROR;
        this.errorCode = errorCode;
        this.totalMs = msSince(startNanos);
    }

    public void agent(ReActAgent.Answer a) { this.agent = a; }

    public static long msSince(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000;
    }
}