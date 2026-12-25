package com.caojie.ridedispatch.assistant.intent;

import com.caojie.ridedispatch.assistant.AssistantProperties;
import com.caojie.ridedispatch.assistant.llm.LlmGate;
import com.caojie.ridedispatch.assistant.session.Session;
import com.caojie.ridedispatch.common.BizException;
import com.caojie.ridedispatch.common.DailyQuota;
import com.caojie.ridedispatch.common.ErrorCode;
import com.caojie.ridedispatch.config.RideDispatchProperties;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.ResponseEntity;
import org.springframework.ai.chat.model.ChatResponse;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

// 验证模型调用的并发上限（舱壁）：超出的请求很快被拒、名额不会越用越多、出错后名额会还回去
class IntentExtractorConcurrencyTest {

    // RETURNS_DEEP_STUBS：prompt().user(..).call().responseEntity(..) 这一串调用可以一次 mock 到底
    private final ChatClient client = mock(ChatClient.class, RETURNS_DEEP_STUBS);
    private final DailyQuota quota = mock(DailyQuota.class);

    private final AtomicInteger inFlight = new AtomicInteger();      // 此刻有几个请求在"模型"里
    private final AtomicInteger maxInFlight = new AtomicInteger();   // 最多同时有几个
    private final AtomicBoolean failNext = new AtomicBoolean();      // 下一次调用让"模型"报错
    // 门闩打开之前，"模型"一直不返回，模拟模型变慢
    private volatile CountDownLatch modelGate = new CountDownLatch(1);

    private IntentExtractor newExtractor(int maxConcurrent, Duration acquireTimeout) {
        ChatClient.Builder builder = mock(ChatClient.Builder.class);
        when(builder.defaultSystem(anyString())).thenReturn(builder);
        when(builder.build()).thenReturn(client);
        when(quota.tryConsume(anyString(), anyLong())).thenReturn(true);

        when(client.prompt().user(anyString()).call().responseEntity(RideIntent.class)).thenAnswer(inv -> {
            int now = inFlight.incrementAndGet();
            maxInFlight.accumulateAndGet(now, Math::max);
            try {
                if (failNext.getAndSet(false)) {
                    throw new RuntimeException("模拟模型报错");
                }
                modelGate.await(5, TimeUnit.SECONDS);
                return new ResponseEntity<ChatResponse, RideIntent>(null, null);
            } finally {
                inFlight.decrementAndGet();
            }
        });

        var rateLimit = new RideDispatchProperties.RateLimit(6, 0.2, 20, 0.333, 200, 2, 5, 0.0167, 3000);
        var props = new RideDispatchProperties(
                new BigDecimal("5.00"), 3, 3.0, 10, "driver:geo:", 15, 5, 30, 300, 24, 30, rateLimit);
        return new IntentExtractor(builder, new LlmGate(quota, props,
                new AssistantProperties(maxConcurrent, acquireTimeout), CircuitBreaker.ofDefaults("test")));
    }

    // 同时发 n 个请求；等被拒的那些超时返回后再打开门闩，放卡在模型里的那些返回。
    // 返回每个请求的结果："OK"，或者错误码的名字
    private List<String> burst(IntentExtractor extractor, int n) throws Exception {
        modelGate = new CountDownLatch(1);
        maxInFlight.set(0);
        ExecutorService pool = Executors.newFixedThreadPool(n);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<String>> futures = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            futures.add(pool.submit(() -> {
                start.await();   // 所有线程就位后一起开跑
                try {
                    extractor.extract("去国贸", Session.empty());
                    return "OK";
                } catch (BizException e) {
                    return e.getErrorCode().name();
                }
            }));
        }
        start.countDown();
        Thread.sleep(800);       // 等待名额的超时是 300 毫秒，这时被拒的已经都返回了
        modelGate.countDown();   // 放卡在模型里的请求返回

        List<String> results = new ArrayList<>();
        for (Future<String> f : futures) {
            results.add(f.get(5, TimeUnit.SECONDS));
        }
        pool.shutdown();
        return results;
    }

    @Test
    void requestsBeyondLimitAreRejectedAsBusy() throws Exception {
        IntentExtractor extractor = newExtractor(2, Duration.ofMillis(300));

        List<String> results = burst(extractor, 5);

        assertThat(maxInFlight.get()).as("同时在模型里的请求不超过上限").isEqualTo(2);
        assertThat(results).filteredOn("OK"::equals).hasSize(2);
        assertThat(results).filteredOn(ErrorCode.ASSISTANT_BUSY.name()::equals)
                .as("超出的请求等 300 毫秒后回「助手有点忙」，不一直卡着").hasSize(3);
    }

    @Test
    void permitsAreNotLeakedAcrossBursts() throws Exception {
        IntentExtractor extractor = newExtractor(2, Duration.ofMillis(300));

        burst(extractor, 5);
        // 第一轮有 3 个没拿到名额。如果 tryAcquire 写进了 try 里，这 3 个会在 finally 里
        // 各多还一个名额，上限从 2 变成 5；第二轮就会有 5 个请求同时进模型
        List<String> second = burst(extractor, 5);

        assertThat(maxInFlight.get()).as("第二轮同时在模型里的请求仍然不超过 2").isEqualTo(2);
        assertThat(second).filteredOn("OK"::equals).hasSize(2);
    }

    @Test
    void permitIsReturnedWhenModelFailsOrQuotaExceeded() {
        IntentExtractor extractor = newExtractor(1, Duration.ofMillis(100));
        modelGate.countDown();   // 这个用例里"模型"立即返回

        // 模型报错：名额要还回去
        failNext.set(true);
        assertThatThrownBy(() -> extractor.extract("去国贸", Session.empty()))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.LLM_UNAVAILABLE));

        // 每日名额用完：名额也要还回去
        when(quota.tryConsume(anyString(), anyLong())).thenReturn(false);
        assertThatThrownBy(() -> extractor.extract("去国贸", Session.empty()))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.DAILY_QUOTA_EXCEEDED));

        // 上限只有 1：前面两次只要有一次没还名额，这次就会因为拿不到名额被拒成 ASSISTANT_BUSY
        when(quota.tryConsume(anyString(), anyLong())).thenReturn(true);
        extractor.extract("去国贸", Session.empty());
    }
}