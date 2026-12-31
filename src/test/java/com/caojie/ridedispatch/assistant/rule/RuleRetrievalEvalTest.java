package com.caojie.ridedispatch.assistant.rule;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

// 用同一套题比各种检索方式。BM25 不调模型，平时跟着一起跑；其他的要花钱，单独跑
class RuleRetrievalEvalTest {

    @Test
    void bm25() throws IOException {
        RetrievalScore s = RetrievalScore.of(new Bm25Retriever(RuleCases.library("5.00")), RuleCases.load("rule-cases.json"));
        System.out.println(s.questions() + " 题\n" + s.line("BM25"));
        // 不是目标，是底线：以后改切块或规则，不小心把检索改坏了，这里会先报警
        assertThat(s.recallAt3()).isGreaterThan(0.45);
    }

    // IDEA 运行配置的环境变量填 RUN_LIVE=true;DASHSCOPE_API_KEY=...，跑完把 target/rag-eval.md 发出来
    @Test
    @EnabledIfEnvironmentVariable(named = "RUN_LIVE", matches = "true")
    void compareAll() throws IOException {
        List<RuleChunk> chunks = RuleCases.library("5.00").chunks();
        List<RetrievalScore.Case> cases = RuleCases.load("rule-cases.json");
        // 超时放宽：这里比的是准不准，不能因为网络抖一下就少一道题
        BailianClient client = new BailianClient(new RagProperties(System.getenv("DASHSCOPE_API_KEY"),
                "https://dashscope.aliyuncs.com", "text-embedding-v4", "qwen3-rerank", Duration.ofSeconds(20)));

        RuleRetriever bm25 = new Bm25Retriever(chunks);
        RuleRetriever vector = new VectorRetriever(chunks,
                client.embed(chunks.stream().map(RuleChunk::withTitle).toList()),
                q -> client.embed(List.of(q)).getFirst());
        RuleRetriever both = new RrfRetriever(bm25, vector);

        Map<String, RuleRetriever> ways = new LinkedHashMap<>();
        ways.put("BM25", bm25);
        ways.put("向量", vector);
        ways.put("BM25 + 向量（RRF）", both);
        ways.put("向量 + 重排", new RerankRetriever(vector, client));
        ways.put("BM25 + 向量 + 重排", new RerankRetriever(both, client));

        StringBuilder table = new StringBuilder("| 方式 | Recall@3 | Recall@10 | 全部查到 | MRR | P95 | 各类 Recall@3 |\n|---|---|---|---|---|---|---|\n");
        StringBuilder detail = new StringBuilder();
        ways.forEach((name, way) -> {
            RetrievalScore s = RetrievalScore.of(way, cases);
            System.out.println(s.line(name));
            table.append(s.line(name)).append('\n');
            detail.append("\n## ").append(name).append("\n\n第一名就对的题，第一名得分：").append(rounded(s.topScoreRight()))
                    .append("\n\n没有答案的题，第一名得分：").append(rounded(s.topScoreNoAnswer()))
                    .append("\n\n没查全的 ").append(s.misses().size()).append(" 题：\n\n```\n")
                    .append(String.join("\n", s.misses())).append("\n```\n");
        });
        Files.writeString(Path.of("target", "rag-eval.md"), table.toString() + detail, StandardCharsets.UTF_8);
    }

    private static List<String> rounded(List<Double> scores) {
        return scores.stream().map(v -> String.format("%.3f", v)).toList();
    }
}
