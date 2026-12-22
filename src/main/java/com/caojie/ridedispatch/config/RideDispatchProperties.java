package com.caojie.ridedispatch.config;

import com.caojie.ridedispatch.enums.ServiceType;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.math.BigDecimal;

// 启动时从 application.yml 的 ride-dispatch 前缀读取的业务配置（取消费、派单半径、超时秒数……）
// 不是 DTO：它不经过 HTTP，和前端无关
@ConfigurationProperties("ride-dispatch")
public record RideDispatchProperties(
        BigDecimal cancellationFee,
        long freeCancellationMinutes,
        double dispatchRadiusKm,
        int candidateDriverLimit,
        String geoKeyPrefix,
        long acceptTimeoutSeconds,
        long dispatchGiveUpMinutes,
        long timeoutFallbackGraceSeconds,
        long heartbeatTimeoutSeconds,     // 司机多久没上报位置算失联
        int orderRetentionHours,
        int traceRetentionDays,
        RateLimit rateLimit) {        // 叫车助手线上对话记录保留多少天，之后定时删除；0 = 不清理

    public record RateLimit(int assistantCapacity, double assistantPerSecond,
                            int guestLoginCapacity, double guestLoginPerSecond,
                            int adminLoginCapacity, double adminLoginPerSecond, int assistantIpCapacity, double assistantIpPerSecond, long dailyLlmCalls) {}

    public String geoKey(ServiceType serviceType) {
        return geoKeyPrefix + serviceType.getCode();
    }

}
