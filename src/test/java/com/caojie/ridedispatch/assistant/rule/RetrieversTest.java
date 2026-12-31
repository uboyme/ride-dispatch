package com.caojie.ridedispatch.assistant.rule;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// 向量检索、融合、重排的计算对不对。不调真模型：向量用手写的两个数，重排用假的
class RetrieversTest {

    private static final RuleChunk A = chunk("A"), B = chunk("B"), C = chunk("C");

    private static RuleChunk chunk(String name) {
        return new RuleChunk(name, "节", "正文" + name, "平台规则");
    }

    private static RuleRetriever ranked(RuleChunk... chunks) {
        return (q, top) -> List.of(chunks).stream().map(c -> new RuleRetriever.Hit(c, 1)).limit(top).toList();
    }

    private static List<RuleChunk> chunksOf(List<RuleRetriever.Hit> hits) {
        return hits.stream().map(RuleRetriever.Hit::chunk).toList();
    }

    @Test
    void vectorFindsTheClosestDirection() {
        var retriever = new VectorRetriever(List.of(A, B, C),
                List.of(new float[]{1, 0}, new float[]{0, 1}, new float[]{0.6f, 0.8f}), q -> new float[]{0, 1});
        assertThat(chunksOf(retriever.search("问题", 2))).containsExactly(B, C);
        assertThat(retriever.search(" ", 2)).isEmpty();
    }

    @Test
    void vectorsMustMatchChunks() {
        assertThatThrownBy(() -> new VectorRetriever(List.of(A, B), List.of(new float[]{1}), q -> null))
                .hasMessageContaining("对不上");
    }

    @Test
    void rrfPrefersWhatBothAgreeOn() {
        // B 两边都是第 2 名，A、C 各只在一边排第 1
        var hits = new RrfRetriever(ranked(A, B), ranked(C, B)).search("问题", 3);
        assertThat(hits.getFirst().chunk()).isEqualTo(B);
        assertThat(hits.getFirst().score()).isEqualTo(2.0 / 62);
    }

    @Test
    void rrfTieIsStable() {
        // 两边名次正好对调，分数一样，按标题排，顺序和传入的先后无关
        assertThat(chunksOf(new RrfRetriever(ranked(A, B), ranked(B, A)).search("问题", 2)))
                .isEqualTo(chunksOf(new RrfRetriever(ranked(B, A), ranked(A, B)).search("问题", 2)));
    }

    @Test
    void rerankReordersCandidates() {
        BailianClient client = mock(BailianClient.class);
        when(client.rerank(anyString(), any(), anyInt())).thenReturn(List.of(
                new BailianClient.Ranked(2, 0.9), new BailianClient.Ranked(0, 0.3)));
        var hits = new RerankRetriever(ranked(A, B, C), client).search("问题", 2);
        assertThat(chunksOf(hits)).containsExactly(C, A);
        assertThat(hits.getFirst().score()).isEqualTo(0.9);
    }

    @Test
    void rerankIsSkippedWhenThereIsNothingToRank() {
        BailianClient client = mock(BailianClient.class);
        assertThat(new RerankRetriever(ranked(), client).search("问题", 3)).isEmpty();
        verify(client, never()).rerank(anyString(), any(), anyInt());
    }
}
