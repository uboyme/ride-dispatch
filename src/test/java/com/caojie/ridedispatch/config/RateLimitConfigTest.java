package com.caojie.ridedispatch.config;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// 限流配置漏写时要启动失败，而不是带着悄悄失效的限流上线
class RateLimitConfigTest {

    @Test
    void validConfigPasses() {
        assertThatCode(() -> new RideDispatchProperties.RateLimit(6, 0.2, 20, 0.333, 200, 2, 5, 0.0167, 3000))
                .doesNotThrowAnyException();
    }

    @Test
    void missingAssistantIpConfigFailsFast() {
        // yml 里漏写 assistant-ip-* 时，绑定出来就是 0 和 0.0
        assertThatThrownBy(() -> new RideDispatchProperties.RateLimit(6, 0.2, 0, 0, 200, 2, 5, 0.0167, 3000))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("assistant-ip-capacity");
    }

    @Test
    void zeroDailyLimitMeansUnlimitedButNegativeIsRejected() {
        assertThatCode(() -> new RideDispatchProperties.RateLimit(6, 0.2, 20, 0.333, 200, 2, 5, 0.0167, 0))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> new RideDispatchProperties.RateLimit(6, 0.2, 20, 0.333, 200, 2, 5, 0.0167, -1))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
