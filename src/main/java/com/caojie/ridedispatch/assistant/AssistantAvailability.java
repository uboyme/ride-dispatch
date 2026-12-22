package com.caojie.ridedispatch.assistant;

import com.caojie.ridedispatch.common.BizException;
import com.caojie.ridedispatch.common.DailyQuota;
import com.caojie.ridedispatch.common.ErrorCode;
import com.caojie.ridedispatch.config.RideDispatchProperties;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

// 助手现在能不能用：手动开关 + 每日名额 + 模型熔断，三者汇总成一个状态给页面
@Slf4j
@Component
@RequiredArgsConstructor
public class AssistantAvailability {

    // 开关放 Redis：不用重启、不用发版就能关；重启后仍然有效；多个实例共用一个开关
    private static final String SWITCH_KEY = "assistant:switch";

    private final StringRedisTemplate redis;
    private final CircuitBreaker llmCircuitBreaker;
    private final DailyQuota dailyQuota;
    private final RideDispatchProperties props;

    // reason：DISABLED（手动关闭）/ QUOTA_EXHAUSTED（今日名额用完）/ MODEL_UNAVAILABLE（模型熔断中）
    public record Status(boolean available, String reason, String message) {}

    public boolean isEnabled() {
        try {
            return !"off".equals(redis.opsForValue().get(SWITCH_KEY));
        } catch (RuntimeException e) {
            // Redis 出错时当作打开：和限流一样，保护措施自己出问题时不连带关掉功能
            log.warn("读取助手开关失败，按打开处理：{}", e.toString());
            return true;
        }
    }

    public void setEnabled(boolean enabled) {
        if (enabled) {
            redis.delete(SWITCH_KEY);
        } else {
            redis.opsForValue().set(SWITCH_KEY, "off");
        }
    }

    public void requireEnabled() {
        if (!isEnabled()) {
            throw new BizException(ErrorCode.ASSISTANT_DISABLED);
        }
    }

    public Status status() {
        if (!isEnabled()) {
            return unavailable("DISABLED", ErrorCode.ASSISTANT_DISABLED);
        }
        if (dailyQuota.exhausted("llm-calls", props.rateLimit().dailyLlmCalls())) {
            return unavailable("QUOTA_EXHAUSTED", ErrorCode.DAILY_QUOTA_EXCEEDED);
        }
        CircuitBreaker.State state = llmCircuitBreaker.getState();
        if (state == CircuitBreaker.State.OPEN || state == CircuitBreaker.State.FORCED_OPEN) {
            return unavailable("MODEL_UNAVAILABLE", ErrorCode.LLM_CIRCUIT_OPEN);
        }
        // 半开也算可用：正需要有请求进来试探
        return new Status(true, null, null);
    }

    private static Status unavailable(String reason, ErrorCode code) {
        return new Status(false, reason, code.getMessage());
    }
}