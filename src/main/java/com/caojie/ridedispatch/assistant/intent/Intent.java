package com.caojie.ridedispatch.assistant.intent;

// 乘客这句话想干什么。一句话可以有多个：先回答问的，再办要办的
public enum Intent {
    CALL_RIDE,        // 要办的事：叫车
    CANCEL,           // 要办的事：取消订单。只出取消卡，乘客点了才取消
    ASK_PROGRESS,     // 问进度："司机到哪了"
    ASK_CANCEL_FEE,   // 打听取消费："取消要钱吗"。只报价，不出取消卡
    ASK_RULE,         // 问平台规则："起步价多少"
    OTHER             // 和叫车无关，礼貌拒绝
}