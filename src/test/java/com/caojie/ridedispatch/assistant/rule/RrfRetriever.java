package com.caojie.ridedispatch.assistant.rule;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

// 只用在对比实验里：测过两种用法都不如单用向量，没有上线，所以放在测试目录。
// 把几种检索的结果合成一份（RRF，倒数排名融合）。只看名次不看分数：
// BM25 的分数能到四十几，向量相似度最多是 1，直接相加等于只听 BM25 的
public class RrfRetriever implements RuleRetriever {

    // 名次加上 60 再取倒数，是论文里的常用值。作用是让前几名差距不要太大：
    // 一边排第 1、另一边没有的，比不过两边都排在前几名的
    private static final int K = 60;
    private static final int CANDIDATES = 20;   // 每种检索各取前 20 名来合

    private final List<RuleRetriever> retrievers;

    public RrfRetriever(RuleRetriever... retrievers) {
        this.retrievers = List.of(retrievers);
    }

    @Override
    public List<Hit> search(String question, int top) {
        Map<RuleChunk, Double> scores = new HashMap<>();
        for (RuleRetriever retriever : retrievers) {
            List<Hit> hits = retriever.search(question, Math.max(CANDIDATES, top));
            for (int i = 0; i < hits.size(); i++) scores.merge(hits.get(i).chunk(), 1.0 / (K + i + 1), Double::sum);
        }
        List<Hit> merged = new ArrayList<>();
        scores.forEach((chunk, score) -> merged.add(new Hit(chunk, score)));
        // 同分很常见（两边名次正好对调），再按标题排，保证同一个问题每次结果一样
        merged.sort(Comparator.comparingDouble(Hit::score).reversed().thenComparing(h -> h.chunk().id()));
        return List.copyOf(merged.subList(0, Math.min(top, merged.size())));
    }
}