package com.caojie.ridedispatch.assistant.rule;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Function;

// 向量检索：意思相近的两段文字，向量的方向也相近。"我家猫能上车不"和"宠物"字面不沾边，方向却很近。
// 不用向量数据库：总共四百多块，全部比一遍不到一毫秒，慢的是把问题变成向量的那次网络请求。
// 向量库省的是"比"的时间，几十万块以上才值得多部署一个服务
public class VectorRetriever implements RuleRetriever {

    private final List<RuleChunk> chunks;
    private final List<float[]> vectors;                    // 和 chunks 一一对应，长度都是 1
    private final Function<String, float[]> embedQuestion;

    public VectorRetriever(List<RuleChunk> chunks, List<float[]> vectors, Function<String, float[]> embedQuestion) {
        if (chunks.size() != vectors.size()) throw new IllegalArgumentException("块和向量数量对不上");
        this.chunks = chunks;
        this.vectors = vectors;
        this.embedQuestion = embedQuestion;
    }

    // 总能找出 top 条，哪怕全都不相关：向量之间永远有个"最近的"。有没有答案要另外判断
    @Override
    public List<Hit> search(String question, int top) {
        if (question == null || question.isBlank()) return List.of();
        float[] q = embedQuestion.apply(question);
        List<Hit> hits = new ArrayList<>(chunks.size());
        for (int i = 0; i < chunks.size(); i++) hits.add(new Hit(chunks.get(i), dot(q, vectors.get(i))));
        hits.sort(Comparator.comparingDouble(Hit::score).reversed());
        return List.copyOf(hits.subList(0, Math.min(top, hits.size())));
    }

    private static double dot(float[] a, float[] b) {
        double sum = 0;
        for (int i = 0; i < a.length; i++) sum += a[i] * b[i];
        return sum;
    }
}