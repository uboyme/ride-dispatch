package com.caojie.ridedispatch.assistant.rule;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

// BM25：看问题里的词在哪一块出现得多，越少见的词越值钱。不调模型，不花钱，也不会超时，
// 所以还有第二个用处：向量接口挂了，退回它
@Component
public class Bm25Retriever implements RuleRetriever {

    // 两个参数用业界常用的默认值，不按我们的题去调：题少，调出来的多半是凑巧
    private static final double K1 = 1.2;   // 同一个词重复出现，加分越来越少
    private static final double B = 0.75;   // 长的块天然词多，要打点折扣

    private final List<RuleChunk> chunks;
    private final List<Map<String, Integer>> termCounts = new ArrayList<>();   // 每一块里，每个词出现几次
    private final List<Integer> lengths = new ArrayList<>();
    private final Map<String, Integer> chunksWithTerm = new HashMap<>();       // 每个词在多少块里出现过
    private final double averageLength;

    // 有两个构造方法时，Spring 不知道该用哪个，要用 @Autowired 指明
    @Autowired
    public Bm25Retriever(RuleLibrary library) {
        this(library.chunks());
    }

    // 给测试用：直接传几块规则进来
    Bm25Retriever(List<RuleChunk> chunks) {
        this.chunks = chunks;
        for (RuleChunk chunk : chunks) {
            List<String> terms = terms(chunk.withTitle());
            Map<String, Integer> counts = new HashMap<>();
            terms.forEach(t -> counts.merge(t, 1, Integer::sum));
            counts.keySet().forEach(t -> chunksWithTerm.merge(t, 1, Integer::sum));
            termCounts.add(counts);
            lengths.add(terms.size());
        }
        averageLength = lengths.stream().mapToInt(Integer::intValue).average().orElse(1);
    }

    @Override
    public List<Hit> search(String question, int top) {
        if (question == null) return List.of();
        var asked = new HashSet<>(terms(question));   // 问题里重复的词只算一次
        List<Hit> hits = new ArrayList<>();
        // 一块一块全算一遍，不建倒排索引：总共就几百块，全算也不到一毫秒
        for (int i = 0; i < chunks.size(); i++) {
            double score = 0;
            for (String term : asked) score += score(term, i);
            if (score > 0) hits.add(new Hit(chunks.get(i), score));
        }
        hits.sort(Comparator.comparingDouble(Hit::score).reversed());
        return List.copyOf(hits.subList(0, Math.min(top, hits.size())));
    }

    private double score(String term, int i) {
        int count = termCounts.get(i).getOrDefault(term, 0);
        if (count == 0) return 0;
        int n = chunksWithTerm.get(term);
        double rarity = Math.log(1 + (chunks.size() - n + 0.5) / (n + 0.5));   // 越少见越大："发票"比"可以"值钱
        double lengthFactor = 1 - B + B * lengths.get(i) / averageLength;
        return rarity * count * (K1 + 1) / (count + K1 * lengthFactor);
    }

    // 中文没有空格，不知道词在哪里断开。这里把相邻两个字当一个词，每个单字也算一个词：
    // "取消" → 取、取消、消。有了单字，"绕远路"和"绕道"才能靠一个"绕"字对上。
    // 试过常用的结巴分词，反而更差：前三名查到 36.9%，这样切是 53.7%
    static List<String> terms(String text) {
        List<String> terms = new ArrayList<>();
        StringBuilder word = new StringBuilder();
        int previous = -1;                       // 前一个汉字；中间隔了标点就断开
        for (int c : text.toLowerCase().codePoints().toArray()) {
            boolean han = Character.UnicodeScript.of(c) == Character.UnicodeScript.HAN;
            if (!han && Character.isLetterOrDigit(c)) {
                word.appendCodePoint(c);
                previous = -1;
                continue;
            }
            if (!word.isEmpty()) {
                terms.add(word.toString());
                word.setLength(0);
            }
            if (han) {
                if (previous != -1) terms.add(Character.toString(previous) + Character.toString(c));
                terms.add(Character.toString(c));
            }
            previous = han ? c : -1;
        }
        if (!word.isEmpty()) terms.add(word.toString());
        return terms;
    }
}