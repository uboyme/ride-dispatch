package com.caojie.ridedispatch.assistant.rule;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class Bm25RetrieverTest {

    private final Bm25Retriever retriever = new Bm25Retriever(List.of(
            new RuleChunk("支付", "发票", "目前不支持开发票。", "平台规则"),
            new RuleChunk("支付", "优惠券", "目前没有优惠券。", "平台规则"),
            new RuleChunk("乘车", "宠物", "目前可以带宠物，要先征得司机同意。", "平台规则")));

    @Test
    void rareWordsWin() {
        // "目前"三块都有，不值钱；"发票"只有一块有，它说了算
        assertThat(retriever.search("目前能开发票吗", 3).getFirst().chunk().section()).isEqualTo("发票");
    }

    @Test
    void differentWordsForTheSameThingFindNothing() {
        // BM25 只认字面：猫就是宠物，它不知道。这正是后面要加向量检索的原因
        assertThat(retriever.search("我家猫能上车不", 3)).isEmpty();
    }

    @Test
    void respectsTopAndEmptyInput() {
        assertThat(retriever.search("目前", 2)).hasSize(2);
        assertThat(retriever.search(null, 3)).isEmpty();
        assertThat(retriever.search("？！", 3)).isEmpty();
    }

    @Test
    void splitsChineseIntoPairs() {
        assertThat(Bm25Retriever.terms("取消订单，WiFi 要10元"))
                .containsExactly("取消", "消订", "订单", "wifi", "10");
        // 标点两边不连成一个词
        assertThat(Bm25Retriever.terms("好的，司机")).containsExactly("好的", "司机");
    }
}
