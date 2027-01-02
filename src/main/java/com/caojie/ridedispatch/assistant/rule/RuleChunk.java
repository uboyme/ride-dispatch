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

    // 检索用的文字，都带上标题。正文里常常不提自己在讲什么：
    // "哪怕接单还不到 3 分钟，也要收"，不带标题就看不出说的是取消费。
    // 法条里的"承运人""旅客"换成乘客平时的说法，不然"出了车祸谁赔我"查不到"承运人应当对旅客的伤亡承担赔偿责任"。
    // 只有检索时换，给模型和乘客看的 text 还是原文，一个字不改
    public String withTitle() {
        String words = source.equals(PLATFORM) ? text : text.replace("承运人", "平台和司机").replace("旅客", "乘客");
        return doc + "｜" + section + "：" + words;
    }
}