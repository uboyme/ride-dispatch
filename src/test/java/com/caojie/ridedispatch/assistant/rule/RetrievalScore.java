package com.caojie.ridedispatch.assistant.rule;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;

// 给一种检索方式打分。所有方式用同一套题、同一种算法
record RetrievalScore(int questions, double recallAt3, double allFound, double mrr,
                      Map<String, Double> recallByGroup, List<String> misses) {

    // expect 是应该查到的块；空的表示规则里没有答案，不在这里算分
    record Case(String id, String group, String text, List<String> expect) {}

    static final int K = 3;

    static RetrievalScore of(RuleRetriever retriever, List<Case> cases) {
        double recall = 0, all = 0, mrr = 0;
        int n = 0;
        Map<String, double[]> groups = new TreeMap<>();
        List<String> misses = new java.util.ArrayList<>();
        for (Case c : cases) {
            if (c.expect().isEmpty()) continue;
            n++;
            List<String> found = retriever.search(c.text(), 10).stream().map(h -> h.chunk().id()).toList();
            List<String> top = found.subList(0, Math.min(K, found.size()));
            long hit = c.expect().stream().filter(top::contains).count();
            double r = (double) hit / c.expect().size();
            recall += r;
            if (hit == c.expect().size()) all++;
            else misses.add(c.id() + " [" + c.group() + "] " + c.text() + "\n      该查到 " + c.expect() + "\n      前三名 " + top);
            // 第一个正确的排在第几：第 1 名得 1 分，第 2 名得 1/2，前 10 都没有得 0
            for (int i = 0; i < found.size(); i++) {
                if (c.expect().contains(found.get(i))) {
                    mrr += 1.0 / (i + 1);
                    break;
                }
            }
            double[] g = groups.computeIfAbsent(c.group(), k -> new double[2]);
            g[0] += r;
            g[1]++;
        }
        Map<String, Double> byGroup = new TreeMap<>();
        groups.forEach((k, v) -> byGroup.put(k, v[0] / v[1]));
        return new RetrievalScore(n, recall / n, all / n, mrr / n, byGroup, misses);
    }
}
