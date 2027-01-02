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
    void doesNotKnowThatCatsArePets() {
        // BM25 只认字面：猫就是宠物，它不知道，反而因为一个"不"字找到了发票。这正是要加向量检索的原因
        assertThat(retriever.search("我家猫行不行", 3)).extracting(h -> h.chunk().section()).containsExactly("发票");
    }

    @Test
    void respectsTopAndEmptyInput() {
        assertThat(retriever.search("目前", 2)).hasSize(2);
        assertThat(retriever.search(null, 3)).isEmpty();
        assertThat(retriever.search("？！", 3)).isEmpty();
    }

    @Test
    void splitsChineseIntoPairsAndSingleCharacters() {
        assertThat(Bm25Retriever.terms("取消，WiFi 要10元"))
                .containsExactly("取", "取消", "消", "wifi", "要", "10", "元");
        // 标点两边不连成一个词，没有"的司"
        assertThat(Bm25Retriever.terms("好的，司机")).containsExactly("好", "好的", "的", "司", "司机", "机");
    }
}
