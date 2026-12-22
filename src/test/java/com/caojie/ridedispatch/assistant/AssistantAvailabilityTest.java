package com.caojie.ridedispatch.assistant;

import com.caojie.ridedispatch.common.BizException;
import com.caojie.ridedispatch.common.ErrorCode;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AssistantAvailabilityTest {

    @Autowired AssistantAvailability availability;
    @Autowired CircuitBreaker llmCircuitBreaker;

    // 开关存在本地 Redis 里、熔断器是全应用共用的 Bean：测完一定恢复，不影响别的测试和本地体验
    @AfterEach
    void restore() {
        availability.setEnabled(true);
        llmCircuitBreaker.reset();
    }

    @Test
    void switchOffRejectsChatsAndShowsInStatus() {
        availability.setEnabled(false);

        assertThatThrownBy(availability::requireEnabled)
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.ASSISTANT_DISABLED));
        assertThat(availability.status().available()).isFalse();
        assertThat(availability.status().reason()).isEqualTo("DISABLED");

        availability.setEnabled(true);
        assertThatCode(availability::requireEnabled).doesNotThrowAnyException();
        assertThat(availability.status().available()).isTrue();
    }

    @Test
    void openBreakerShowsModelUnavailable() {
        llmCircuitBreaker.transitionToOpenState();

        assertThat(availability.status().available()).isFalse();
        assertThat(availability.status().reason()).isEqualTo("MODEL_UNAVAILABLE");
    }
}