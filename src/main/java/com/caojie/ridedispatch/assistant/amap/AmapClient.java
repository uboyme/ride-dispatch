package com.caojie.ridedispatch.assistant.amap;

import com.caojie.ridedispatch.common.BizException;
import com.caojie.ridedispatch.common.ErrorCode;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.util.UriBuilder;
import tools.jackson.databind.JsonNode;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
/*
*
* public class AmapClient {
    构造方法                       // 造 HTTP 客户端
    public inputTips(...)          // 关键词 → 多个候选
    public geocode(...)            // ← 新写的：明确地址 → 一个坐标
    private get(...)               // 公共：发请求 + 检查 status
    private toPlace(...)           // 公共：拆 "经度,纬度"
    private text(...)              // 公共：[] 转 ""
}
* */
@Component
public class AmapClient {

    private final RestClient restClient;
    private final AmapProperties props;

    // 高德对查不到的地址不返回空结果，而是 status=0 + 这个 info。
    // 它是正常的"没找到"，不是服务故障，不能抛"地图服务不可用"
    private static final String NO_DATA = "ENGINE_RESPONSE_DATA_ERROR";

    public AmapClient(AmapProperties props) {
        // 连接和读取都设超时：高德卡住时，不能让叫车请求一直挂着
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(props.timeout());
        factory.setReadTimeout(props.timeout());
        this.restClient = RestClient.builder()
                .baseUrl("https://restapi.amap.com")
                .requestFactory(factory)
                .build();
        this.props = props;
    }

    // 输入提示：一个关键词返回多个候选，给用户挑（"国贸"可能是地铁站，也可能是商城）
    public List<Place> inputTips(String keywords) {
        JsonNode body = get(b -> b.path("/v3/assistant/inputtips")
                .queryParam("keywords", keywords)
                .queryParam("city", props.city())
                .queryParam("citylimit", true)        // 只要本市的结果
                .queryParam("key", props.webKey())
                .build());

        List<Place> places = new ArrayList<>();
        for (JsonNode tip : body.path("tips")) {
            toPlace(text(tip.path("name")), text(tip.path("district")), tip.path("location"))
                    .ifPresent(places::add);
        }
        return places;
    }

    // 地理编码：一个明确的地址 → 一个坐标；找不到返回 empty
    public Optional<Place> geocode(String address) {
        JsonNode body = get(b -> b.path("/v3/geocode/geo")
                .queryParam("address", address)
                .queryParam("city", props.city())
                .queryParam("key", props.webKey())
                .build());

        JsonNode first = body.path("geocodes").path(0);   // 取第一个结果
        return toPlace(text(first.path("formatted_address")),
                text(first.path("district")),
                first.path("location"));
    }

    // 统一发请求 + 检查 status；两个接口共用
    private JsonNode get(Function<UriBuilder, URI> uri) {
        JsonNode body;
        try {
            body = restClient.get().uri(uri).retrieve().body(JsonNode.class);
        } catch (RestClientException e) {
            // 不把 e 带出去：它的 message 里有完整 URL，URL 里有 Key，一打日志 Key 就泄露了
            throw new BizException(ErrorCode.MAP_SERVICE_UNAVAILABLE,
                    "调用高德失败：" + e.getClass().getSimpleName());
        }
        if (body == null) {
            throw new BizException(ErrorCode.MAP_SERVICE_UNAVAILABLE, "高德返回失败：空响应");
        }
        if (!"1".equals(text(body.path("status")))) {
            String info = text(body.path("info"));
            if (NO_DATA.equals(info)) {
                return body;   // 当作没结果：后面取 geocodes / tips 都是空，自然得到 empty
            }
            throw new BizException(ErrorCode.MAP_SERVICE_UNAVAILABLE, "高德返回失败：" + info);
        }
        return body;
    }
    // 把高德的 "经度,纬度" 拼成 Place；location 不是字符串（比如 []）或为空就返回 empty
    private Optional<Place> toPlace(String name, String district, JsonNode loc) {
        if (!loc.isString() || loc.asString().isBlank()) {
            return Optional.empty();
        }
        String[] lngLat = loc.asString().split(",");
        return Optional.of(new Place(name, district,
                Double.parseDouble(lngLat[0]), Double.parseDouble(lngLat[1])));
    }

    // 高德的文字字段没值时不给空字符串，而是给 []，统一转成 ""
    private String text(JsonNode node) {
        return node.isString() ? node.asString() : "";
    }
}
