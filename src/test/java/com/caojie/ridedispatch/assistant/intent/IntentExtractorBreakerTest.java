package com.caojie.ridedispatch.assistant.intent;

import com.caojie.ridedispatch.assistant.AssistantProperties;
import com.caojie.ridedispatch.assistant.llm.LlmGate;
import com.caojie.ridedispatch.assistant.session.Session;
import com.caojie.ridedispatch.common.BizException;
import com.caojie.ridedispatch.common.DailyQuota;
import com.caojie.ridedispatch.common.ErrorCode;
import com.caojie.ridedispatch.config.RideDispatchProperties;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.ResponseEntity;
import org.springframework.ai.chat.model.ChatResponse;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

// 熔断器接进模型调用后的行为：跳闸后不调模型也不占名额、模型恢复后能自己恢复、名额用完不算模型失败
class IntentExtractorBreakerTest {

    private final ChatClient client = mock(ChatClient.class, RETURNS_DEEP_STUBS);
    private final DailyQuota quota = mock(DailyQuota.class);
    private final AtomicInteger modelCalls = new AtomicInteger();
    private final AtomicBoolean modelDown = new AtomicBoolean();

    // 小号熔断器，测试跑得快：4 次里错一半就打开，打开 300 毫秒后自动半开，半开时放 1 个试探请求
    private final CircuitBreaker breaker = CircuitBreaker.of("test", CircuitBreakerConfig.custom()
            .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
            .slidingWindowSize(4)
            .minimumNumberOfCalls(4)
            .failureRateThreshold(50)
            .waitDurationInOpenState(Duration.ofMillis(300))
            .permittedNumberOfCallsInHalfOpenState(1)
            .automaticTransitionFromOpenToHalfOpenEnabled(true)
            .build());

    private IntentExtractor extractor;

    @BeforeEach
    void setUp() {
        ChatClient.Builder builder = mock(ChatClient.Builder.class);
        when(builder.defaultSystem(anyString())).thenReturn(builder);
        when(builder.build()).thenReturn(client);
        when(quota.tryConsume(anyString(), anyLong())).thenReturn(true);
        when(client.prompt().user(anyString()).call().responseEntity(RideIntent.class)).thenAnswer(inv -> {
            modelCalls.incrementAndGet();
            if (modelDown.get()) {
                throw new RuntimeException("模拟百炼不可用");
            }
            return new ResponseEntity<ChatResponse, RideIntent>(null, null);
        });

        var rateLimit = new RideDispatchProperties.RateLimit(6, 0.2, 20, 0.333, 200, 2, 5, 0.0167, 3000);
        var props = new RideDispatchProperties(
                new BigDecimal("5.00"), 3, 3.0, 10, "driver:geo:", 15, 5, 30, 300, 24, 30, rateLimit);
        extractor = new IntentExtractor(builder, new LlmGate(quota, props,
                new AssistantProperties(8, Duration.ofSeconds(2)), breaker));
    }

    // 调一次，成功返回 null，失败返回错误码
    private ErrorCode call() {
        try {
            extractor.extract("去国贸", Session.empty());
            return null;
        } catch (BizException e) {
            return e.getErrorCode();
        }
    }

    @Test
    void opensAfterRepeatedFailuresThenFailsFastWithoutCallingModel() {
        modelDown.set(true);
        for (int i = 0; i < 4; i++) {
            assertThat(call()).isEqualTo(ErrorCode.LLM_UNAVAILABLE);
        }
        assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);

        int modelCallsBefore = modelCalls.get();
        clearInvocations(quota);
        assertThat(call()).isEqualTo(ErrorCode.LLM_CIRCUIT_OPEN);
        assertThat(modelCalls.get()).as("熔断打开时不调模型").isEqualTo(modelCallsBefore);
        verify(quota, never()).tryConsume(anyString(), anyLong());   // 也不占每日名额
    }

    @Test
    void recoversByItselfWhenModelIsBack() throws InterruptedException {
        modelDown.set(true);
        for (int i = 0; i < 4; i++) {
            call();
        }
        assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);

        modelDown.set(false);
        Thread.sleep(600);
        // 没有任何请求进来，也自动转成了半开：状态接口靠这个才能报告"可以再试"
        assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.HALF_OPEN);

        assertThat(call()).as("试探请求成功").isNull();
        assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    @Test
    void quotaExceededIsNotModelFailureAndGivesBackProbePermission() {
        breaker.transitionToOpenState();
        breaker.transitionToHalfOpenState();   // 半开：只放 1 个试探请求

        when(quota.tryConsume(anyString(), anyLong())).thenReturn(false);
        assertThat(call()).isEqualTo(ErrorCode.DAILY_QUOTA_EXCEEDED);

        // 上一次拿了唯一的试探许可却没调模型。如果没有 releasePermission，
        // 这次会被拒成 LLM_CIRCUIT_OPEN，熔断器卡在半开出不来
        when(quota.tryConsume(anyString(), anyLong())).thenReturn(true);
        assertThat(call()).isNull();
        assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }
}