package com.caojie.ridedispatch.auth;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.caojie.ridedispatch.entity.Passenger;
import com.caojie.ridedispatch.entity.RideOrder;
import com.caojie.ridedispatch.mapper.PassengerMapper;
import com.caojie.ridedispatch.mapper.RideOrderMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

// D5 验收：乘客身份只从 token 来，A 看不到、也取消不了 B 的订单。
// 真的发 HTTP 请求，走完整的拦截器 → 参数解析器 → Controller 链路
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AuthFlowTest {

    // 起终点在上海：附近没有模拟司机，订单停在待派单
    private static final String ORDER_BODY = """
            {"serviceType":1,"startLng":121.473701,"startLat":31.230416,"startAddress":"测试起点",
             "endLng":121.499718,"endLat":31.239703,"endAddress":"测试终点"}""";

    @Value("${local.server.port}") private int port;
    @Autowired private JsonMapper json;
    @Autowired private RideOrderMapper orderMapper;

    private final HttpClient http = HttpClient.newHttpClient();
    private final List<Long> passengers = new ArrayList<>();
    @Autowired private PassengerMapper passengerMapper;

    @Test
    void passengerCannotTouchOthersOrder() throws Exception {
        String a = guest();
        String b = guest();

        JsonNode created = call("POST", "/orders", ORDER_BODY, a);
        assertThat(created.path("code").asInt()).isEqualTo(0);
        long orderId = created.path("data").path("id").asLong();

        assertThat(code("GET", "/orders/" + orderId, a)).isEqualTo(0);            // 自己的：能看
        assertThat(code("GET", "/orders/" + orderId, b)).isEqualTo(40402);        // 别人的：当作不存在
        assertThat(code("POST", "/orders/" + orderId + "/cancel", b)).isEqualTo(40402);   // 也取消不了
        assertThat(code("GET", "/orders/" + orderId, null)).isEqualTo(40100);     // 没登录
        assertThat(code("GET", "/orders/" + orderId, "x".repeat(32))).isEqualTo(40100);   // 伪造的 token
    }

    // 游客登录，返回 token；记下乘客 id，测试结束时删他的订单
    private String guest() throws Exception {
        JsonNode r = call("POST", "/auth/guest", null, null);
        passengers.add(r.path("data").path("userId").asLong());
        return r.path("data").path("token").asString();
    }

    private int code(String method, String path, String token) throws Exception {
        return call(method, path, null, token).path("code").asInt();
    }

    private JsonNode call(String method, String path, String body, String token) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
        if (token != null) b.header("Authorization", "Bearer " + token);
        if (body != null) b.header("Content-Type", "application/json");
        b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        return json.readTree(http.send(b.build(), HttpResponse.BodyHandlers.ofString()).body());
    }

    @AfterEach
    void cleanUp() {
        if (!passengers.isEmpty()) {
            orderMapper.delete(new LambdaQueryWrapper<RideOrder>().in(RideOrder::getPassengerId, passengers));
            passengerMapper.delete(new LambdaQueryWrapper<Passenger>().in(Passenger::getId, passengers));
        }
    }

    @Autowired private StringRedisTemplate redis;

    @Test
    void guestIdIsNotReusedAfterRedisIsCleared() throws Exception {
        // 删掉旧的计数器，模拟 Redis 重启后数据清空
        redis.delete("passenger:id:seq");
        guest();
        redis.delete("passenger:id:seq");
        guest();
        assertThat(passengers.get(1)).as("Redis 清空后，新游客不能拿到别人用过的 id")
                .isNotEqualTo(passengers.get(0));
    }
}