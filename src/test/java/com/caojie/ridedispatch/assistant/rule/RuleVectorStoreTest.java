package com.caojie.ridedispatch.assistant.rule;

import com.caojie.ridedispatch.entity.RuleVector;
import com.caojie.ridedispatch.mapper.RuleVectorMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

// 数据库用一个 Map 顶替，模型用假的：第几次被算到，向量就是几
class RuleVectorStoreTest {

    private final Map<String, byte[]> table = new HashMap<>();
    private final RuleVectorMapper mapper = mock(RuleVectorMapper.class);
    private final BailianClient client = mock(BailianClient.class);
    private int embedded;

    @BeforeEach
    void setUp() {
        when(mapper.selectByIds(anyCollection())).thenAnswer(call -> ((Collection<?>) call.getArgument(0)).stream()
                .filter(table::containsKey).map(h -> row((String) h, table.get(h))).toList());
        when(mapper.saveIfAbsent(any())).thenAnswer(call -> {
            RuleVector v = call.getArgument(0);
            table.putIfAbsent(v.getTextHash(), v.getVector());
            return 1;
        });
        when(client.embed(anyList())).thenAnswer(call -> ((List<?>) call.getArgument(0)).stream()
                .map(t -> new float[]{++embedded}).toList());
    }

    private static RuleVector row(String hash, byte[] vector) {
        RuleVector v = new RuleVector();
        v.setTextHash(hash);
        v.setVector(vector);
        return v;
    }

    private static RuleChunk chunk(String text) {
        return new RuleChunk("文档", "节" + text, text, "平台规则");
    }

    private RuleVectorStore store(String model) {
        return new RuleVectorStore(mapper, client, new RagProperties("key", "url", model, "rerank", Duration.ofSeconds(1)));
    }

    @Test
    void secondStartDoesNotComputeAgain() {
        List<RuleChunk> chunks = List.of(chunk("a"), chunk("b"));
        List<float[]> first = store("v4").load(chunks);
        List<float[]> second = store("v4").load(chunks);
        assertThat(embedded).isEqualTo(2);
        assertThat(second.get(0)).isEqualTo(first.get(0));
        assertThat(second.get(1)).isEqualTo(first.get(1));
    }

    @Test
    void onlyTheChangedChunkIsComputedAndOrderIsKept() {
        store("v4").load(List.of(chunk("a"), chunk("b")));
        // a 不变，中间插进一条新的
        List<float[]> vectors = store("v4").load(List.of(chunk("a"), chunk("new"), chunk("b")));
        assertThat(embedded).isEqualTo(3);
        assertThat(vectors).extracting(v -> v[0]).containsExactly(1f, 3f, 2f);
    }

    @Test
    void anotherModelStartsOver() {
        store("v4").load(List.of(chunk("a")));
        store("v5").load(List.of(chunk("a")));
        assertThat(embedded).isEqualTo(2);
    }

    @Test
    void finishedBatchesSurviveAFailure() {
        List<RuleChunk> chunks = IntStream.range(0, 15).mapToObj(i -> chunk("t" + i)).toList();
        when(client.embed(anyList()))
                .thenAnswer(call -> ((List<?>) call.getArgument(0)).stream().map(t -> new float[]{1}).toList())
                .thenThrow(new IllegalStateException("断网"));
        assertThatThrownBy(() -> store("v4").load(chunks)).hasMessage("断网");
        assertThat(table).hasSize(10);   // 第一批 10 条已经存下，下次只用算剩下的 5 条
    }

    @Test
    void floatsSurviveTheRoundTrip() {
        float[] v = {0.1f, -0.25f, 1e-7f};
        assertThat(RuleVectorStore.decode(RuleVectorStore.encode(v))).isEqualTo(v);
        assertThat(RuleVectorStore.encode(new float[1024])).hasSize(4096);
    }
}
