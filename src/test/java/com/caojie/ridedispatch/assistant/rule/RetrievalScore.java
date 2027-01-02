package com.caojie.ridedispatch.assistant.rule;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

// 给一种检索方式打分。所有方式用同一套题、同一种算法
record RetrievalScore(int questions, double recallAt3, double recallAt10, double allFound, double mrr, long p95Ms,
                      Map<String, Double> recallByGroup, List<String> misses,
                      List<Double> topScoreRight, List<Double> topScoreNoAnswer) {

    // expect 是应该查到的块，每一项都要查到；空的表示规则里没有答案。
    // 一项里用 | 隔开的是几个都算对的答案：司机绕路，网约车办法和民法典都有规定，查到一条就够
    record Case(String id, String group, String text, List<String> expect) {}

    static final int K = 3;

    static RetrievalScore of(RuleRetriever retriever, List<Case> cases) {
        double recall = 0, recall10 = 0, all = 0, mrr = 0;
        int n = 0;
        Map<String, double[]> groups = new TreeMap<>();
        List<String> misses = new ArrayList<>();
        List<Long> times = new ArrayList<>();
        List<Double> right = new ArrayList<>(), noAnswer = new ArrayList<>();
        for (Case c : cases) {
            long t0 = System.nanoTime();
            List<RuleRetriever.Hit> hits = retriever.search(c.text(), 10);
            times.add((System.nanoTime() - t0) / 1_000_000);
            if (c.expect().isEmpty()) {
                noAnswer.add(hits.isEmpty() ? 0 : hits.getFirst().score());
                continue;
            }
            n++;
            List<String> found = hits.stream().map(h -> h.chunk().id()).toList();
            List<String> top = found.subList(0, Math.min(K, found.size()));
            double r = share(c, top);
            recall += r;
            recall10 += share(c, found);
            if (r == 1) all++;
            else misses.add(c.id() + " [" + c.group() + "] " + c.text() + "\n      该查到 " + c.expect() + "\n      前三名 " + top);
            // 第一个正确的排在第几：第 1 名得 1 分，第 2 名得 1/2，前 10 都没有得 0
            for (int i = 0; i < found.size(); i++) {
                String id = found.get(i);
                if (c.expect().stream().anyMatch(need -> matches(need, id))) {
                    mrr += 1.0 / (i + 1);
                    if (i == 0) right.add(hits.getFirst().score());
                    break;
                }
            }
            double[] g = groups.computeIfAbsent(c.group(), k -> new double[2]);
            g[0] += r;
            g[1]++;
        }
        Map<String, Double> byGroup = new TreeMap<>();
        groups.forEach((k, v) -> byGroup.put(k, v[0] / v[1]));
        times.sort(null);
        right.sort(null);
        noAnswer.sort(null);
        long p95 = times.get((int) Math.ceil(times.size() * 0.95) - 1);
        return new RetrievalScore(n, recall / n, recall10 / n, all / n, mrr / n, p95, byGroup, misses, right, noAnswer);
    }

    // 该查到的几项里，查到了几成
    private static double share(Case c, List<String> found) {
        return (double) c.expect().stream().filter(need -> found.stream().anyMatch(id -> matches(need, id))).count()
                / c.expect().size();
    }

    private static boolean matches(String need, String id) {
        return Arrays.asList(need.split("\\|")).contains(id);
    }

    String line(String name) {
        return String.format("| %s | %.1f%% | %.1f%% | %.1f%% | %.3f | %d ms | %s |", name,
                recallAt3 * 100, recallAt10 * 100, allFound * 100, mrr, p95Ms,
                String.join("，", recallByGroup.entrySet().stream()
                        .map(e -> e.getKey() + " " + Math.round(e.getValue() * 100)).toList()));
    }
}
