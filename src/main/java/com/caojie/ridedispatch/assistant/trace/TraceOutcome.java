package com.caojie.ridedispatch.assistant.trace;

public enum TraceOutcome {
    CARD,           // 出了确认卡
    NEED_CHOICE,    // 地点有多个候选，让乘客选
    ASK_FROM,       // 缺起点，追问
    ASK_TO,         // 缺终点，追问
    NOT_FOUND,      // 地点没找到
    NOT_SUPPORTED,  // 闲聊、和叫车无关
    DEPART_LATER,   // 要预约，暂不支持
    REPROMPT,       // 空消息或选的序号不对，重新提示
    ANSWERED,       // 提问，ReAct 查到并回答了
    FALLBACK,       // 提问，ReAct 没答出来，退回工作流的答案
    CANCEL_CARD,    // 出了取消卡，或告知不能取消
    NO_ORDER,       // 问进度或取消，但没有进行中的订单
    ERROR           // 出错
}