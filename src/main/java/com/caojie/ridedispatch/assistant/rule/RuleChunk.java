package com.caojie.ridedispatch.assistant.rule;

// 规则切成的一小块，也是检索的最小单位：一个小标题加它下面的正文。
// doc 是文档标题（"取消订单"），section 是小标题（"司机接单以后"）
public record RuleChunk(String doc, String section, String text) {

    // 全库唯一，题目里用它标明"应该查到哪一块"
    public String id() {
        return doc + "/" + section;
    }

    // 检索和给模型看的都带上标题。正文里常常不提自己在讲什么：
    // "哪怕接单还不到 3 分钟，也要收"，不带标题就看不出说的是取消费
    public String withTitle() {
        return doc + "｜" + section + "：" + text;
    }
}