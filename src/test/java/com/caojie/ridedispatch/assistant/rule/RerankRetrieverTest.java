package com.caojie.ridedispatch.assistant.rule;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// 不调真模型：重排用假的，只验证候选怎么送进去、结果怎么对回来
class RerankRetrieverTest {

    private static final RuleChunk A = chunk("A"), B = chunk("B"), C = chunk("C");

    private final BailianClient client = mock(BailianClient.class);

    private static RuleChunk chunk(String name) {
        return new RuleChunk(name, "节", "正文" + name, "平台规则");
    }

    @Test
    void reordersTheCandidates() {
        RuleRetriever first = (question, top) -> List.of(
                new RuleRetriever.Hit(A, 0.9), new RuleRetriever.Hit(B, 0.8), new RuleRetriever.Hit(C, 0.7));
        // 模型说：第 2 段（C）最相关，其次是第 0 段（A）
        when(client.rerank("问题", List.of("A｜节：正文A", "B｜节：正文B", "C｜节：正文C"), 2))
                .thenReturn(List.of(new BailianClient.Ranked(2, 0.95), new BailianClient.Ranked(0, 0.3)));

        List<RuleRetriever.Hit> hits = new RerankRetriever(first, client).search("问题", 2);

        assertThat(hits).containsExactly(new RuleRetriever.Hit(C, 0.95), new RuleRetriever.Hit(A, 0.3));
    }

    @Test
    void modelIsNotCalledWithoutCandidates() {
        assertThat(new RerankRetriever((question, top) -> List.of(), client).search("问题", 3)).isEmpty();
        verify(client, never()).rerank(anyString(), any(), anyInt());
    }
}
