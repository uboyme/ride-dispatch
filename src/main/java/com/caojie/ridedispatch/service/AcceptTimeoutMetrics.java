package com.caojie.ridedispatch.service;

import com.caojie.ridedispatch.config.RideDispatchProperties;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.Duration;

// 记录接单超时的处理误差，导出到 Prometheus：ride_accept_timeout_error_seconds
@Component
@RequiredArgsConstructor
public class AcceptTimeoutMetrics {
    private final MeterRegistry registry;
    private final RideDispatchProperties properties;

    // source：mq = 延迟消息处理的，scan = 定时扫描处理的。返回误差毫秒数，方便打日志
    public long record(String source, long dispatchedAtMillis) {
        long errorMs = System.currentTimeMillis() - dispatchedAtMillis - properties.acceptTimeoutSeconds() * 1000;
        registry.timer("ride.accept.timeout.error", "source", source)
                .record(Duration.ofMillis(Math.max(errorMs, 0)));
        return errorMs;
    }
}
