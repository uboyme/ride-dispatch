package com.caojie.ridedispatch.assistant.rule;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

// 查规则：向量捞 20 块，重排选 3 块。用不了的时候退回 BM25，准确率低一些，但总比答不上来好
@Slf4j
@Component
public class RagRuleBook implements RuleBook {

    private static final int TOP = 3;

    // 重排的第一名低于这个分，就当规则里没有。实测 0.49 以下没有误伤，这里再留一点余量：
    // 漏过去的，后面还有模型对着原文判断；误伤的，乘客直接听到"没查到"，补不回来
    static final double MIN_SCORE = 0.45;

    private static final Duration RETRY = Duration.ofMinutes(5);
    // 出一次错就歇 30 秒。每次都去试的话，百炼故障期间，每个乘客都要先白等几秒超时
    private static final long COOL_DOWN_MS = 30_000;

    private final RuleLibrary library;
    private final Bm25Retriever bm25;
    private final RuleVectorStore store;
    private final BailianClient client;
    private final RagProperties props;

    private volatile RuleRetriever smart;      // 向量 + 重排；向量还没准备好时是空的
    private volatile long skipUntil;

    public RagRuleBook(RuleLibrary library, Bm25Retriever bm25, RuleVectorStore store,
                       BailianClient client, RagProperties props) {
        this.library = library;
        this.bm25 = bm25;
        this.store = store;
        this.client = client;
        this.props = props;
    }

    // 应用启动完再准备，而且另开一个线程：第一次要算四百多块，得十几秒，不能让整个应用等它。
    // 派单和助手毫无关系，更不能因为百炼出故障就启动不了
    @EventListener(ApplicationReadyEvent.class)
    public void prepareInBackground() {
        if (props.apiKey() == null || props.apiKey().isBlank()) {
            log.warn("没有配置百炼 Key，查规则只用 BM25");
            return;
        }
        Thread.ofVirtual().name("rule-vectors").start(() -> {
            while (!prepare()) {
                try {
                    Thread.sleep(RETRY);
                } catch (InterruptedException e) {
                    return;
                }
            }
        });
    }

    boolean prepare() {
        try {
            List<RuleChunk> chunks = library.chunks();
            smart = new RerankRetriever(
                    new VectorRetriever(chunks, store.load(chunks), q -> client.embed(List.of(q)).getFirst()), client);
            return true;
        } catch (RuntimeException e) {
            log.warn("规则向量没准备好，先用 BM25，{} 分钟后再试", RETRY.toMinutes(), e);
            return false;
        }
    }

    @Override
    public List<RulePassage> search(String question) {
        if (question == null || question.isBlank()) return List.of();
        return passages(find(question));
    }

    private List<RuleRetriever.Hit> find(String question) {
        RuleRetriever retriever = smart;
        if (retriever != null && System.currentTimeMillis() >= skipUntil) {
            try {
                return retriever.search(question, TOP).stream().filter(h -> h.score() >= MIN_SCORE).toList();
            } catch (RuntimeException e) {
                skipUntil = System.currentTimeMillis() + COOL_DOWN_MS;
                log.warn("向量检索失败，{} 秒内改用 BM25", COOL_DOWN_MS / 1000, e);
            }
        }
        return bm25.search(question, TOP);
    }

    // 找的时候用小块，才找得准；给出去的时候，平台规则给整篇，因为答案常分在几节里：
    // "取消怎么收费"要看"接单以后"和"到达以后"两节。一篇平均才一百来字，多给一点没负担。
    // 法规只给查到的那一条，一部法有几万字，不能整部给
    private List<RulePassage> passages(List<RuleRetriever.Hit> hits) {
        Set<RulePassage> passages = new LinkedHashSet<>();     // 两块来自同一篇时，只给一次
        for (RuleRetriever.Hit hit : hits) {
            RuleChunk chunk = hit.chunk();
            if (!chunk.source().equals(RuleChunk.PLATFORM)) {
                passages.add(new RulePassage(chunk.doc() + " " + chunk.section(), chunk.text(), chunk.source()));
                continue;
            }
            String doc = library.chunks().stream().filter(c -> c.doc().equals(chunk.doc()))
                    .map(c -> c.section() + "：" + c.text()).collect(Collectors.joining("\n"));
            passages.add(new RulePassage(chunk.doc(), doc, chunk.source()));
        }
        return List.copyOf(passages);
    }
}