package com.caojie.ridedispatch.assistant.rule;

// 评测用：应用启动后向量是在后台准备的，没准备好之前走的是 BM25。
// 不等它的话，前几道题测到的就不是线上的检索方式
public final class RuleBookSetup {

    private RuleBookSetup() {}

    public static void ready(RuleBook book) {
        if (!((RagRuleBook) book).prepare()) throw new IllegalStateException("规则向量没准备好，看日志里的原因");
    }
}
