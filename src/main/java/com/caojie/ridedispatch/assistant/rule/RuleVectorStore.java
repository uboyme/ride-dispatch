package com.caojie.ridedispatch.assistant.rule;

import com.caojie.ridedispatch.entity.RuleVector;
import com.caojie.ridedispatch.mapper.RuleVectorMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.DigestUtils;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

// 规则的向量：先从 MySQL 里拿，没有的才调百炼算，算完存起来。
// 不存的话，每次重启都要把四百多块重算一遍，又慢又花钱，百炼那时正好出故障就启动不了检索
@Slf4j
@Component
public class RuleVectorStore {

    private static final int BATCH = 10;

    private final RuleVectorMapper mapper;
    private final BailianClient client;
    private final String model;

    public RuleVectorStore(RuleVectorMapper mapper, BailianClient client, RagProperties props) {
        this.mapper = mapper;
        this.client = client;
        this.model = props.embeddingModel();
    }

    // 返回的顺序和传进来的一样
    public List<float[]> load(List<RuleChunk> chunks) {
        Map<String, String> texts = new LinkedHashMap<>();
        for (RuleChunk chunk : chunks) texts.put(hash(chunk), chunk.withTitle());

        Map<String, float[]> vectors = new HashMap<>();
        for (RuleVector saved : mapper.selectByIds(texts.keySet())) {
            vectors.put(saved.getTextHash(), decode(saved.getVector()));
        }
        List<String> missing = texts.keySet().stream().filter(h -> !vectors.containsKey(h)).toList();

        // 算一批存一批：算到一半断了，下次从断的地方接着算，不用从头来
        for (int from = 0; from < missing.size(); from += BATCH) {
            List<String> batch = missing.subList(from, Math.min(from + BATCH, missing.size()));
            List<float[]> computed = client.embed(batch.stream().map(texts::get).toList());
            for (int i = 0; i < batch.size(); i++) {
                RuleVector row = new RuleVector();
                row.setTextHash(batch.get(i));
                row.setVector(encode(computed.get(i)));
                mapper.saveIfAbsent(row);
                vectors.put(batch.get(i), computed.get(i));
            }
        }
        log.info("规则向量准备好了：共 {} 块，这次新算 {} 块", chunks.size(), missing.size());
        return chunks.stream().map(c -> vectors.get(hash(c))).toList();
    }

    // 指纹里带上模型名：换了模型，旧向量就不能用了，两个模型算出来的数字没法比。
    // MD5 在这里只用来判断内容变没变，不是用来保密的
    private String hash(RuleChunk chunk) {
        return DigestUtils.md5DigestAsHex((model + "\n" + chunk.withTitle()).getBytes(StandardCharsets.UTF_8));
    }

    static byte[] encode(float[] vector) {
        ByteBuffer buffer = ByteBuffer.allocate(vector.length * Float.BYTES);
        for (float v : vector) buffer.putFloat(v);
        return buffer.array();
    }

    static float[] decode(byte[] bytes) {
        ByteBuffer buffer = ByteBuffer.wrap(bytes);
        float[] vector = new float[bytes.length / Float.BYTES];
        for (int i = 0; i < vector.length; i++) vector[i] = buffer.getFloat();
        return vector;
    }
}