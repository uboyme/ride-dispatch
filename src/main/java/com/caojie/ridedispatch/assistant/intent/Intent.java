package com.caojie.ridedispatch.assistant.intent;

// 乘客这句话想干什么。先分流，再办事
public enum Intent {
    CALL_RIDE,      // 叫车
    ASK_PROGRESS,   // 问进度："司机到哪了"（D8 做）
    CANCEL,         // 取消订单（D8 做，也要走确认卡）
    ASK_RULE,       // 问平台规则："取消要钱吗"（D10 用 RAG 回答）
    OTHER           // 和叫车无关，礼貌拒绝
}
