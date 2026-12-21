package com.caojie.ridedispatch.auth;

import com.caojie.ridedispatch.mapper.DriverMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.*;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// D5 验收（司机端）：司机只能以自己的身份操作，WebSocket 握手要验证 token
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class DriverAuthTest {

    @Value("${local.server.port}") private int port;
    @Autowired private JsonMapper json;
    @Autowired private DriverMapper driverMapper;

    private final HttpClient http = HttpClient.newHttpClient();
    private final List<Long> drivers = new ArrayList<>();

    @Test
    void driverCanOnlyActAsHimself() throws Exception {
        JsonNode a = register(1);
        JsonNode b = register(2);
        String tokenA = a.path("token").asString();
        long idA = a.path("driver").path("id").asLong();
        long idB = b.path("driver").path("id").asLong();

        assertThat(code("GET", "/drivers/" + idA, tokenA)).isEqualTo(0);          // 查自己：可以
        assertThat(code("GET", "/drivers/" + idB, tokenA)).isEqualTo(40300);      // 冒充别的司机：拒绝
        assertThat(code("POST", "/drivers/" + idB + "/offline", tokenA)).isEqualTo(40300);
        assertThat(code("GET", "/drivers/" + idA, null)).isEqualTo(40100);        // 没登录

        String passenger = call("POST", "/auth/guest", null).path("data").path("token").asString();
        assertThat(code("GET", "/drivers/" + idA, passenger)).isEqualTo(40300);   // 乘客调司机接口：角色不对
    }

    @Test
    void webSocketRequiresDriverToken() throws Exception {
        String driverToken = register(3).path("token").asString();
        String passengerToken = call("POST", "/auth/guest", null).path("data").path("token").asString();

        assertThat(handshakeStatus(driverToken)).isEqualTo(101);     // 司机的 token：握手成功（101 = 切换到 WebSocket 协议）
        assertThat(handshakeStatus(null)).isEqualTo(401);            // 没有 token：握手被拒
        assertThat(handshakeStatus(passengerToken)).isEqualTo(401);  // 乘客的 token：角色不对，同样被拒
    }

    // 尝试连 WebSocket，返回握手的 HTTP 状态码：成功是 101，被拒是服务端返回的状态码
    private int handshakeStatus(String token) throws Exception {
        String url = "ws://localhost:" + port + "/ws/driver" + (token == null ? "" : "?token=" + token);
        try {
            WebSocket ws = http.newWebSocketBuilder()
                    .buildAsync(URI.create(url), new WebSocket.Listener() {})
                    .get(5, TimeUnit.SECONDS);
            ws.sendClose(WebSocket.NORMAL_CLOSURE, "").join();
            return 101;
        } catch (ExecutionException e) {
            if (e.getCause() instanceof WebSocketHandshakeException h) {
                return h.getResponse().statusCode();
            }
            throw e;
        }
    }
    // 注册一个测试司机，返回 data（含 driver 和 token）；手机号按时间生成，每次运行不重复
    private JsonNode register(int no) throws Exception {
        String phone = "139" + String.format("%08d", (System.currentTimeMillis() / 1000 % 1_000_000) * 100 + no);
        String body = """
                {"name":"测试司机","phone":"%s","carPlate":"测A%05d","carModel":"测试车","carColor":"白色","serviceType":1}"""
                .formatted(phone, no);
        JsonNode data = call("POST", "/drivers", body, null).path("data");
        drivers.add(data.path("driver").path("id").asLong());
        return data;
    }

    private int code(String method, String path, String token) throws Exception {
        return call(method, path, null, token).path("code").asInt();
    }

    private JsonNode call(String method, String path, String body) throws Exception {
        return call(method, path, body, null);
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
        if (!drivers.isEmpty()) driverMapper.deleteByIds(drivers);
    }
}
