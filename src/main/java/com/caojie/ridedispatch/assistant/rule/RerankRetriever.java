package com.caojie.ridedispatch.assistant.rule;

import java.util.List;

// 两步走：先用便宜的办法从四百多块里捞出 20 块，再让重排模型仔细读这 20 块，重新排队。
// 向量是问题和规则各变成一个点再比远近，一条讲四件事就被平均了；重排是两段放在一起读，能认出其中一句说的正是这个。
// 更准，但更慢更贵，所以只看前 20 块，不看全部
public class RerankRetriever implements RuleRetriever {

    private static final int CANDIDATES = 20;

    private final RuleRetriever first;
    private final BailianClient client;

    public RerankRetriever(RuleRetriever first, BailianClient client) {
        this.first = first;
        this.client = client;
    }

    @Override
    public List<Hit> search(String question, int top) {
        List<Hit> candidates = first.search(question, CANDIDATES);
        if (candidates.isEmpty()) return List.of();
        List<String> texts = candidates.stream().map(h -> h.chunk().withTitle()).toList();
        return client.rerank(question, texts, Math.min(top, texts.size())).stream()
                .map(r -> new Hit(candidates.get(r.index()).chunk(), r.score())).toList();
    }
}