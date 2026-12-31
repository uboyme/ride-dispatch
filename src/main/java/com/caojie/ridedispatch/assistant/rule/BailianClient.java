package com.caojie.ridedispatch.assistant.rule;

import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

// 调百炼的向量接口：一段文字进去，1024 个数字出来，意思相近的文字，数字也相近。
// 自己发 HTTP，没用 Spring AI 的 EmbeddingModel：就一个请求，自己写看得清楚，后面的重排接口也放这里。
// 超时单独设：查规则只是回答里的一步，不能像聊天那样等 8 秒
@Component
public class BailianClient {

    private static final int EMBED_BATCH = 10;   // 接口限制：一次最多 10 段文字

    private final RestClient restClient;
    private final RagProperties props;

    public BailianClient(RagProperties props) {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(props.timeout());
        factory.setReadTimeout(props.timeout());
        this.restClient = RestClient.builder()
                .baseUrl(props.baseUrl())
                .defaultHeader("Authorization", "Bearer " + props.apiKey())
                .requestFactory(factory)
                .build();
        this.props = props;
    }

    // 每段文字变成一个向量，顺序和传进来的一样。向量的长度都化成 1，之后两个向量相乘再相加就是余弦相似度
    public List<float[]> embed(List<String> texts) {
        List<float[]> vectors = new ArrayList<>();
        for (int from = 0; from < texts.size(); from += EMBED_BATCH) {
            List<String> batch = texts.subList(from, Math.min(from + EMBED_BATCH, texts.size()));
            JsonNode data = post("/compatible-mode/v1/embeddings",
                    Map.of("model", props.embeddingModel(), "input", batch, "encoding_format", "float")).path("data");
            if (data.size() != batch.size()) throw new IllegalStateException("向量接口返回的数量不对：" + data.size());
            float[][] ordered = new float[batch.size()][];
            for (JsonNode item : data) ordered[item.path("index").asInt()] = unit(item.path("embedding"));
            vectors.addAll(List.of(ordered));
        }
        return vectors;
    }

    // 重排：把问题和每段文字放在一起读，逐对打分，按从高到低返回前 top 个
    public List<Ranked> rerank(String question, List<String> documents, int top) {
        JsonNode results = post("/compatible-api/v1/reranks", Map.of(
                "model", props.rerankModel(), "query", question, "documents", documents, "top_n", top)).path("results");
        if (results.isEmpty()) throw new IllegalStateException("重排接口没有返回结果");
        List<Ranked> ranked = new ArrayList<>();
        for (JsonNode r : results) ranked.add(new Ranked(r.path("index").asInt(), r.path("relevance_score").asDouble()));
        return ranked;
    }

    // index 是传进去的第几段
    public record Ranked(int index, double score) {}

    private JsonNode post(String path, Map<String, Object> body) {
        JsonNode response = restClient.post().uri(path)
                .contentType(MediaType.APPLICATION_JSON).body(body)
                .retrieve().body(JsonNode.class);
        if (response == null) throw new IllegalStateException("百炼返回了空响应");
        return response;
    }

    static float[] unit(JsonNode numbers) {
        float[] v = new float[numbers.size()];
        double sum = 0;
        for (int i = 0; i < v.length; i++) {
            v[i] = (float) numbers.get(i).asDouble();
            sum += v[i] * v[i];
        }
        float length = (float) Math.sqrt(sum);
        for (int i = 0; i < v.length; i++) v[i] /= length;
        return v;
    }
}