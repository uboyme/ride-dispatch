package com.caojie.ridedispatch.assistant.rule;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

// 两份排名怎么合成一份
class RrfRetrieverTest {

    private static final RuleChunk A = chunk("A"), B = chunk("B"), C = chunk("C");

    private static RuleChunk chunk(String name) {
        return new RuleChunk(name, "节", "正文" + name, "平台规则");
    }

    // 假的检索：不管问什么，都按给定的顺序返回
    private static RuleRetriever ranked(RuleChunk... chunks) {
        return (question, top) -> Arrays.stream(chunks).map(c -> new RuleRetriever.Hit(c, 1)).limit(top).toList();
    }

    private static List<RuleChunk> merge(RuleRetriever one, RuleRetriever two, int top) {
        return new RrfRetriever(one, two).search("问题", top).stream().map(RuleRetriever.Hit::chunk).toList();
    }

    @Test
    void whatBothSidesFoundComesFirst() {
        // B 两边都排第 2：1/62 + 1/62，比 A、C 只在一边排第 1 的 1/61 高
        var hits = new RrfRetriever(ranked(A, B), ranked(C, B)).search("问题", 3);
        assertThat(hits.getFirst().chunk()).isEqualTo(B);
        assertThat(hits.getFirst().score()).isEqualTo(2.0 / 62);
    }

    @Test
    void sameScoreAlwaysComesInTheSameOrder() {
        // 两边名次正好对调，分数一样；换个传入顺序，结果不能变
        assertThat(merge(ranked(A, B), ranked(B, A), 2)).isEqualTo(merge(ranked(B, A), ranked(A, B), 2));
    }

    @Test
    void oneSideMayFindNothing() {
        assertThat(merge(ranked(), ranked(A, B), 1)).containsExactly(A);
        assertThat(merge(ranked(), ranked(), 3)).isEmpty();
    }
}
