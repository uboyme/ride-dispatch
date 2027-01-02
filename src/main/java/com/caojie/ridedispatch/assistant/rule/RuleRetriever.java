package com.caojie.ridedispatch.assistant.rule;

import java.util.List;

// 一种检索方式。BM25、向量、两者融合都实现它，用同一套题比哪个找得准
public interface RuleRetriever {

    // 最相关的排前面，最多 top 条；一点关系都没有的不返回
    List<Hit> search(String question, int top);

    // score 只能在同一种检索方式里比大小：BM25 的 8 分和向量的 0.6 分不是一把尺子
    record Hit(RuleChunk chunk, double score) {}
}
