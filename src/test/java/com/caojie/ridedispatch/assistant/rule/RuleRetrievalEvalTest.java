package com.caojie.ridedispatch.assistant.rule;

import org.junit.jupiter.api.Test;

import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;

// 用同一套题比各种检索方式。BM25 不调模型，平时跟着一起跑
class RuleRetrievalEvalTest {

    @Test
    void bm25() throws IOException {
        RetrievalScore s = RetrievalScore.of(new Bm25Retriever(RuleCases.library("5.00")), RuleCases.load("rule-cases.json"));
        System.out.println(s.questions() + " 题\n| 方式 | Recall@3 | Recall@10 | 全部查到 | MRR | P95 | 各类 Recall@3 |\n" + s.line("BM25"));
        // 不是目标，是底线：以后改切块或规则，不小心把检索改坏了，这里会先报警
        assertThat(s.recallAt3()).isGreaterThan(0.45);
    }
}
