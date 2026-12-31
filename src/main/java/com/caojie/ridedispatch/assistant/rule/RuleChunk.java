package com.caojie.ridedispatch.assistant.rule;

// 规则切成的一小块，也是检索的最小单位。平台规则一节一块，法规一条一块。
// doc 是文档标题（"取消订单""民法典"），section 是小标题（"司机接单以后""第八百一十三条（运输合同）"），
// source 是出处：法规写全名和版本，平台规则写"平台规则"
public record RuleChunk(String doc, String section, String text, String source) {

    static final String PLATFORM = "平台规则";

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