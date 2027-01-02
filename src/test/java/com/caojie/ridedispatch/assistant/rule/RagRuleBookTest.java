package com.caojie.ridedispatch.assistant.rule;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// 规则库是真的，模型是假的
class RagRuleBookTest {

    private final RuleVectorStore store = mock(RuleVectorStore.class);
    private final BailianClient client = mock(BailianClient.class);
    private RuleLibrary library;
    private RagRuleBook book;

    @BeforeEach
    void setUp() throws IOException {
        library = RuleCases.library("5.00");
        book = new RagRuleBook(library, new Bm25Retriever(library), store, client,
                new RagProperties("key", "url", "embed", "rerank", Duration.ofSeconds(1)));
        // 每一块的向量都一样，候选就是规则库里最前面的 20 块，再由假的重排指定名次
        when(store.load(anyList())).thenAnswer(call -> ((List<?>) call.getArgument(0)).stream()
                .map(c -> new float[]{1}).toList());
        when(client.embed(anyList())).thenReturn(List.of(new float[]{1}));
    }

    private void rerankReturns(BailianClient.Ranked... ranked) {
        when(client.rerank(anyString(), anyList(), anyInt())).thenReturn(List.of(ranked));
    }

    @Test
    void usesBm25UntilVectorsAreReady() {
        assertThat(book.search("可以开发票吗").getFirst().title()).isEqualTo("支付和发票");
        verify(client, never()).embed(anyList());
    }

    @Test
    void usesRerankOnceReady() {
        book.prepare();
        rerankReturns(new BailianClient.Ranked(0, 0.9));
        assertThat(book.search("随便问")).singleElement()
                .extracting(RulePassage::title).isEqualTo(library.chunks().getFirst().doc());
    }

    @Test
    void platformRulesComeAsWholeDocumentsOnlyOnce() {
        book.prepare();
        // 前两块都来自"取消订单"，只给一篇，而且两节都在里面
        rerankReturns(new BailianClient.Ranked(1, 0.9), new BailianClient.Ranked(2, 0.8));
        assertThat(book.search("取消订单怎么收费")).singleElement().extracting(RulePassage::text).asString()
                .contains("司机接单以后：", "司机到达以后：", "上车以后：");
    }

    @Test
    void lawsComeAsOneArticle() {
        // 只用 BM25，用法条的原话去问，一定排第一
        RulePassage law = book.search("不得途中甩客或者故意绕道行驶，不得违规收费").getFirst();
        assertThat(law.title()).startsWith("网约车管理办法 第二十五条");
        assertThat(law.text()).contains("故意绕道行驶").doesNotContain("第二十六条");
        assertThat(law.source()).contains("2022年11月30日修正");   // 出处带版本，法律会修改
    }

    @Test
    void lowScoreMeansNothingFound() {
        book.prepare();
        rerankReturns(new BailianClient.Ranked(0, RagRuleBook.MIN_SCORE - 0.01));
        assertThat(book.search("离婚了孩子归谁")).isEmpty();
    }

    @Test
    void failureFallsBackToBm25AndStopsTryingForAWhile() {
        book.prepare();
        when(client.embed(anyList())).thenThrow(new IllegalStateException("百炼超时"));
        assertThat(book.search("可以开发票吗").getFirst().title()).isEqualTo("支付和发票");
        assertThat(book.search("可以开发票吗").getFirst().title()).isEqualTo("支付和发票");
        verify(client, times(1)).embed(anyList());   // 第二次没有再去试，乘客不用白等
    }

    @Test
    void failingToPrepareKeepsBm25Working() {
        when(store.load(anyList())).thenThrow(new IllegalStateException("百炼超时"));
        assertThat(book.prepare()).isFalse();
        assertThat(book.search("可以开发票吗")).isNotEmpty();
    }

    @Test
    void emptyQuestionFindsNothing() {
        assertThat(book.search(null)).isEmpty();
        assertThat(book.search("  ")).isEmpty();
    }
}
