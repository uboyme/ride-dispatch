package com.caojie.ridedispatch.assistant.rule;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

// 不调真模型，向量用手写的两个数，只验证"找方向最接近的"算得对不对
class VectorRetrieverTest {

    private static final RuleChunk A = chunk("A"), B = chunk("B"), C = chunk("C");

    private static RuleChunk chunk(String name) {
        return new RuleChunk(name, "节", "正文" + name, "平台规则");
    }

    @Test
    void findsTheClosestDirection() {
        // 问题指向正上方：B 完全同向，C 偏一点，A 垂直
        var retriever = new VectorRetriever(List.of(A, B, C),
                List.of(new float[]{1, 0}, new float[]{0, 1}, new float[]{0.6f, 0.8f}), q -> new float[]{0, 1});

        List<RuleRetriever.Hit> hits = retriever.search("问题", 2);

        assertThat(hits).extracting(RuleRetriever.Hit::chunk).containsExactly(B, C);
        assertThat(hits.get(1).score()).isCloseTo(0.8, within(1e-6));
    }

    @Test
    void emptyQuestionIsNotSentToTheModel() {
        var retriever = new VectorRetriever(List.of(A), List.of(new float[]{1}),
                q -> { throw new AssertionError("不该调用模型"); });
        assertThat(retriever.search(" ", 3)).isEmpty();
        assertThat(retriever.search(null, 3)).isEmpty();
    }

    @Test
    void vectorsMustMatchChunks() {
        assertThatThrownBy(() -> new VectorRetriever(List.of(A, B), List.of(new float[]{1}), q -> null))
                .hasMessageContaining("对不上");
    }

    @Test
    void vectorsAreScaledToLengthOne() {
        float[] v = BailianClient.unit(JsonMapper.builder().build().readTree("[3, 4]"));
        assertThat(v).containsExactly(new float[]{0.6f, 0.8f}, within(1e-6f));
    }
}
