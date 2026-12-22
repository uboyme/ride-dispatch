package com.caojie.ridedispatch.assistant.intent;

import com.caojie.ridedispatch.assistant.AssistantProperties;
import com.caojie.ridedispatch.assistant.session.Session;
import com.caojie.ridedispatch.common.BizException;
import com.caojie.ridedispatch.common.DailyQuota;
import com.caojie.ridedispatch.common.ErrorCode;
import com.caojie.ridedispatch.config.RideDispatchProperties;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;

import java.math.BigDecimal;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class IntentExtractorQuotaTest {

    @Test
    void 名额用完时返回50304_而且不调模型() {
        // 假的模型客户端：只用来确认"没被调用"
        ChatClient.Builder builder = mock(ChatClient.Builder.class);
        ChatClient client = mock(ChatClient.class);
        when(builder.defaultSystem(anyString())).thenReturn(builder);
        when(builder.build()).thenReturn(client);

        // 假的配额：直接说"用完了"
        DailyQuota quota = mock(DailyQuota.class);
        when(quota.tryConsume(eq("llm-calls"), anyLong())).thenReturn(false);

        // 值和 application.yml 一致；配额已经 mock 成"用完了"，这里只要 rateLimit() 不是 null 就行
        var rateLimit = new RideDispatchProperties.RateLimit(6, 0.2, 20, 0.333, 200, 2, 5, 0.0167, 3000);
        var props = new RideDispatchProperties(
                new BigDecimal("5.00"), 3, 3.0, 10, "driver:geo:", 15, 5, 30, 300, 24, 30, rateLimit);

        IntentExtractor extractor = new IntentExtractor(builder, quota, props,
                new AssistantProperties(8, Duration.ofSeconds(2)), CircuitBreaker.ofDefaults("test"));

        // session 传 null：配额检查在调模型之前（只排在拿并发名额之后），根本走不到用 session 的地方。
        // 如果这里报了空指针，说明检查被挪到了拼模型输入之后
        assertThatThrownBy(() -> extractor.extract("去国贸", Session.empty()))
                .isInstanceOfSatisfying(BizException.class, e ->
                        assertThat(e.getErrorCode())
                                .as("应该是名额用完，不能被 catch 改成 50303")
                                .isEqualTo(ErrorCode.DAILY_QUOTA_EXCEEDED));

        verify(client, never()).prompt();   // 名额用完就不该再花钱调模型
    }
}