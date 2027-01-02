package com.caojie.ridedispatch.assistant.rule;

import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;

import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

// 调百炼的向量接口：一段文字进去，1024 个数字出来，意思相近的文字，数字也相近。
// 自己发 HTTP，没用 Spring AI 的 EmbeddingModel：就一个请求，自己写看得清楚，后面的重排接口也放这里。
// 超时单独设：查规则只是回答里的一步，不能像聊天那样等 8 秒
@Slf4j
@Component
public class BailianClient {

    private static final int EMBED_BATCH = 10;   // 接口限制：一次最多 10 段文字
    // 连接和读取的超时分开：正常几十毫秒就连上，1 秒还连不上就是网络抖了，早点放弃才来得及重试
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(1);

    private final RestClient restClient;
    private final RagProperties props;

    public BailianClient(RagProperties props) {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(CONNECT_TIMEOUT);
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
        JsonNode response;
        try {
            response = send(path, body);
        } catch (ResourceAccessException e) {
            if (!neverConnected(e)) throw e;
            log.warn("连不上百炼，马上重试一次：{}", e.getMessage());
            response = send(path, body);
        }
        if (response == null) throw new IllegalStateException("百炼返回了空响应");
        return response;
    }

    private JsonNode send(String path, Map<String, Object> body) {
        return restClient.post().uri(path)
                .contentType(MediaType.APPLICATION_JSON).body(body)
                .retrieve().body(JsonNode.class);
    }

    // 只有没连上才重试：请求没发出去，再来一次又快又没有副作用。
    // 连上了但回得慢（Read timed out）不重试，说明对方已经慢了，再等一遍只会让乘客多等几秒。
    // 两种超时是同一个异常类，只能看文字区分
    static boolean neverConnected(ResourceAccessException e) {
        Throwable cause = e.getCause();
        return cause instanceof ConnectException
                || cause instanceof SocketTimeoutException && String.valueOf(cause.getMessage()).startsWith("Connect");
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