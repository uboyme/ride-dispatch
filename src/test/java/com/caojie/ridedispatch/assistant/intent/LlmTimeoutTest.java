package com.caojie.ridedispatch.assistant.intent;

import com.caojie.ridedispatch.assistant.session.Session;
import com.caojie.ridedispatch.common.BizException;
import com.caojie.ridedispatch.common.ErrorCode;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// 验证模型调用的超时和重试真的按配置生效：起一个"永远不回复"的假模型服务，
// 把 base-url 指过去，看多久报错、一共被请求了几次。
// 配置写了不等于生效：属性名拼错，Spring 不会报错，只会悄悄用默认值（60 秒、重试 3 次）
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class LlmTimeoutTest {

    private static final AtomicInteger requests = new AtomicInteger();
    private static final HttpServer slowServer = startSlowServer();

    @Autowired private IntentExtractor extractor;

    // 收到请求就一直不回复（睡 60 秒），模拟模型服务卡死
    private static HttpServer startSlowServer() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", exchange -> {
                requests.incrementAndGet();
                try {
                    Thread.sleep(60_000);
                } catch (InterruptedException ignored) {
                }
                exchange.close();
            });
            server.setExecutor(java.util.concurrent.Executors.newCachedThreadPool());
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @DynamicPropertySource
    static void pointToSlowServer(DynamicPropertyRegistry registry) {
        registry.add("spring.ai.openai.base-url", () -> "http://127.0.0.1:" + slowServer.getAddress().getPort() + "/v1");
        registry.add("spring.ai.openai.api-key", () -> "test-key");
    }

    @Test
    void timesOutAndRetriesOnceThenGivesUp() {
        long start = System.currentTimeMillis();

        assertThatThrownBy(() -> extractor.extract("从王府井去望京", Session.empty()))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getErrorCode())
                .isEqualTo(ErrorCode.LLM_UNAVAILABLE);

        long elapsed = System.currentTimeMillis() - start;
        System.out.printf("卡死的模型：%d 次请求后放弃，耗时 %d ms%n", requests.get(), elapsed);

        assertThat(requests.get()).isEqualTo(2);       // 第 1 次 + 重试 1 次
        assertThat(elapsed).isBetween(16_000L, 25_000L);   // 8 秒 × 2，加上重试前的等待；默认配置会是 4 分钟
    }

    @AfterAll
    static void stop() {
        slowServer.stop(0);
    }
}