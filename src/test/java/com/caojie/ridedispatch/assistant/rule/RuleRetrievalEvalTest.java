package com.caojie.ridedispatch.assistant.rule;

import org.junit.jupiter.api.Test;

import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;

// 用同一套题比各种检索方式。BM25 不调模型，平时跟着一起跑；向量检索要花钱，单独跑
class RuleRetrievalEvalTest {

    @Test
    void bm25() throws IOException {
        RetrievalScore s = RetrievalScore.of(new Bm25Retriever(RuleCases.library("5.00")), RuleCases.load("rule-cases.json"));
        System.out.printf("BM25：%d 题，Recall@3 %.1f%%，全部查到 %.1f%%，MRR %.3f%n各类 Recall@3：%s%n没查全的：%n%s%n",
                s.questions(), s.recallAt3() * 100, s.allFound() * 100, s.mrr(), s.recallByGroup(), String.join("\n", s.misses()));
        // 不是目标，是底线：以后改切块或规则，不小心把检索改坏了，这里会先报警
        assertThat(s.recallAt3()).isGreaterThan(0.55);
    }
}
