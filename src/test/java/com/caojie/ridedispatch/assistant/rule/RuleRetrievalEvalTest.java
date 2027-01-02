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
import java.util.function.Function;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

// 用同一套题比各种检索方式。BM25 不调模型，平时跟着一起跑；其他的要花钱，单独跑
class RuleRetrievalEvalTest {

    private static final String HEAD = "| 方式 | Recall@3 | Recall@10 | 全部查到 | MRR | P95 | 各类 Recall@3 |\n|---|---|---|---|---|---|---|\n";

    @Test
    void bm25() throws IOException {
        RetrievalScore s = RetrievalScore.of(new Bm25Retriever(RuleCases.library("5.00")), RuleCases.load("rule-cases.json"));
        System.out.println(s.questions() + " 题\n" + HEAD + s.line("BM25"));
        // 不是目标，是底线：以后改切块或规则，不小心把检索改坏了，这里会先报警
        assertThat(s.recallAt3()).isGreaterThan(0.5);
    }

    // IDEA 运行配置的环境变量填 RUN_LIVE=true;DASHSCOPE_API_KEY=...，结果写到 target/rag-eval.md
    @Test
    @EnabledIfEnvironmentVariable(named = "RUN_LIVE", matches = "true")
    void compareAll() throws IOException {
        List<RuleChunk> chunks = RuleCases.library("5.00").chunks();
        List<RetrievalScore.Case> cases = RuleCases.load("rule-cases.json");
        // 超时放宽：这里比的是准不准，不能因为网络抖一下就少一道题
        BailianClient client = new BailianClient(new RagProperties(System.getenv("DASHSCOPE_API_KEY"),
                "https://dashscope.aliyuncs.com", "text-embedding-v4", "qwen3-rerank", Duration.ofSeconds(20)));

        List<float[]> vectors = client.embed(chunks.stream().map(RuleChunk::withTitle).toList());
        Function<String, float[]> embed = q -> client.embed(List.of(q)).getFirst();

        RuleRetriever bm25 = new Bm25Retriever(chunks);
        RuleRetriever vector = new VectorRetriever(chunks, vectors, embed);

        Map<String, RuleRetriever> ways = new LinkedHashMap<>();
        ways.put("BM25", bm25);
        ways.put("向量", vector);
        // BM25 加了单字以后变强了，融合再测一次才公平
        RuleRetriever both = new RrfRetriever(bm25, vector);
        ways.put("BM25 + 向量", both);
        // 重排只在候选里挑，候选怎么来也有影响，三种都试
        RuleRetriever apart = new RrfRetriever(only(chunks, vectors, embed, true), only(chunks, vectors, embed, false));
        ways.put("向量 → 重排", new RerankRetriever(vector, client));
        ways.put("BM25 + 向量 → 重排", new RerankRetriever(both, client));
        ways.put("向量，两个库分开找 → 重排", new RerankRetriever(apart, client));

        // RAG_WAY=向量 → 重排：只测这一种，改完检索后复查用
        String only = System.getenv("RAG_WAY");
        if (only != null && !only.isBlank()) ways.keySet().removeIf(name -> !name.equals(only));

        StringBuilder table = new StringBuilder(HEAD);
        StringBuilder detail = new StringBuilder();
        ways.forEach((name, way) -> {
            RetrievalScore s = RetrievalScore.of(way, cases);
            table.append(s.line(name)).append('\n');
            detail.append("\n## ").append(name).append("\n\n第一名就对的题，第一名得分：").append(rounded(s.topScoreRight()))
                    .append("\n\n没有答案的题，第一名得分：").append(rounded(s.topScoreNoAnswer()))
                    .append("\n\n没查全的 ").append(s.misses().size()).append(" 题：\n\n```\n")
                    .append(String.join("\n", s.misses())).append("\n```\n");
            // 这两题以前查不到客运合同那两条：第八百二十三条（伤亡）、第八百二十四条（随身物品）
            for (String q : List.of("坐车出了车祸我受伤了，谁赔我", "放在车里的电脑被司机弄坏了，要赔吗")) {
                table.append("\n").append(name).append("，").append(q).append(" → ")
                        .append(way.search(q, 3).stream().map(h -> h.chunk().id()).toList()).append("\n");
            }
        });
        System.out.println(table);
        Files.writeString(Path.of("target", "rag-eval.md"), table.toString() + detail, StandardCharsets.UTF_8);
    }

    // 只在平台规则里找，或者只在法规里找
    private static RuleRetriever only(List<RuleChunk> chunks, List<float[]> vectors,
                                      Function<String, float[]> embed, boolean platform) {
        List<Integer> kept = IntStream.range(0, chunks.size())
                .filter(i -> chunks.get(i).source().equals(RuleChunk.PLATFORM) == platform).boxed().toList();
        return new VectorRetriever(kept.stream().map(chunks::get).toList(), kept.stream().map(vectors::get).toList(), embed);
    }

    private static List<String> rounded(List<Double> scores) {
        return scores.stream().map(v -> String.format("%.3f", v)).toList();
    }
}
