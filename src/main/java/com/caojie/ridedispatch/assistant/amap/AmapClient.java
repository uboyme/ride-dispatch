package com.caojie.ridedispatch.assistant.amap;

import com.caojie.ridedispatch.common.BizException;
import com.caojie.ridedispatch.common.ErrorCode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.util.UriBuilder;
import tools.jackson.databind.JsonNode;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Function;

@Slf4j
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

    // 驾车路线：沿着马路的一串 [经度, 纬度]；查不到路返回空列表
    public List<double[]> drivingRoute(double fromLng, double fromLat, double toLng, double toLat) {
        return routePoints(get(b -> b.path("/v3/direction/driving")
                .queryParam("origin", lngLat(fromLng, fromLat))
                .queryParam("destination", lngLat(toLng, toLat))
                .queryParam("key", props.webKey())
                .build()));
    }

    // 高德把路线切成很多小段（直行、右转……），每段一串坐标 "经度,纬度;经度,纬度"，这里接成一条线
    static List<double[]> routePoints(JsonNode body) {
        List<double[]> points = new ArrayList<>();
        String last = "";
        for (JsonNode step : body.path("route").path("paths").path(0).path("steps")) {
            for (String p : text(step.path("polyline")).split(";")) {
                // 上一段的终点就是下一段的起点，只留一个
                if (p.isBlank() || p.equals(last)) continue;
                last = p;
                String[] lngLat = p.split(",");
                points.add(new double[]{Double.parseDouble(lngLat[0]), Double.parseDouble(lngLat[1])});
            }
        }
        return points;
    }

    // 高德要求坐标最多 6 位小数，司机上报的位置可能更长
    static String lngLat(double lng, double lat) {
        return String.format(Locale.ROOT, "%.6f,%.6f", lng, lat);
    }

    // 统一发请求 + 检查 status；三个接口共用
    private JsonNode get(Function<UriBuilder, URI> uri) {
        JsonNode body;
        try {
            body = restClient.get().uri(uri).retrieve().body(JsonNode.class);
        } catch (RestClientException e) {
            // 不把 e 本身打出来：它的 message 里有完整 URL，URL 里有 Key。
            // 只记最底层的原因（如 SocketTimeoutException: Read timed out），这一层不带 URL，
            // 出错时才分得清是超时、连不上还是域名解析失败
            Throwable cause = e.getMostSpecificCause();
            log.warn("调用高德失败：{}: {}", cause.getClass().getSimpleName(), cause.getMessage());
            throw new BizException(ErrorCode.MAP_SERVICE_UNAVAILABLE);
        }
        if (body == null) {
            log.warn("高德返回失败：空响应");
            throw new BizException(ErrorCode.MAP_SERVICE_UNAVAILABLE);
        }
        if (!"1".equals(text(body.path("status")))) {
            String info = text(body.path("info"));
            if (NO_DATA.equals(info)) {
                return body;   // 当作没结果：后面取 geocodes / tips 都是空，自然得到 empty
            }
            // info 是高德的错误标识（如 INVALID_USER_KEY、DAILY_QUERY_OVER_LIMIT），排查时最有用，只进日志
            log.warn("高德返回失败：{}", info);
            throw new BizException(ErrorCode.MAP_SERVICE_UNAVAILABLE);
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
    private static String text(JsonNode node) {
        return node.isString() ? node.asString() : "";
    }
}