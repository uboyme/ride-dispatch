package com.caojie.ridedispatch.assistant.rule;

import org.springframework.test.util.ReflectionTestUtils;

// 评测用：应用启动后向量是在后台准备的，没准备好之前走的是 BM25。
// 不等它的话，前几道题测到的就不是线上的检索方式
public final class RuleBookSetup {

    private RuleBookSetup() {}

    public static void ready(RuleBook book) {
        if (!((RagRuleBook) book).prepare()) throw new IllegalStateException("规则向量没准备好，看日志里的原因");
    }

    // 向量检索失败后，到什么时候为止都用 BM25。线上这样做是对的，评测时却会悄悄换掉被测的东西：
    // 有一次 25 道题连着走了 BM25，报告里一点都看不出来
    public static long skipUntil(RuleBook book) {
        return (long) ReflectionTestUtils.getField(book, "skipUntil");
    }
}
