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
        int traceRetentionDays,        // 叫车助手线上对话记录保留多少天，之后定时删除；0 = 不清理
        RateLimit rateLimit) {

    // 限流配置（令牌桶）：capacity 是一口气最多几次，perSecond 是长期平均每秒几次
    public record RateLimit(
            int assistantCapacity, double assistantPerSecond,       // 每个乘客的助手对话
            int assistantIpCapacity, double assistantIpPerSecond,   // 每个 IP 的助手对话
            int guestLoginCapacity, double guestLoginPerSecond,     // 每个 IP 的游客登录
            int adminLoginCapacity, double adminLoginPerSecond,     // 每个 IP 的管理员登录
            long dailyLlmCalls) {                                    // 全站每天最多调几次模型；0 = 不限制

        // 启动时检查：yml 里漏写一项时，这里的值是 0。容量和速度都是 0 的桶，
        // Lua 里算过期时间会得到 0/0，脚本报错，RateLimiter 按"Redis 出错"放行，
        // 这道限流就悄悄失效了。所以漏配直接让应用起不来，而不是带着失效的限流上线
        public RateLimit {
            requirePositive("assistant", assistantCapacity, assistantPerSecond);
            requirePositive("assistant-ip", assistantIpCapacity, assistantIpPerSecond);
            requirePositive("guest-login", guestLoginCapacity, guestLoginPerSecond);
            requirePositive("admin-login", adminLoginCapacity, adminLoginPerSecond);
            if (dailyLlmCalls < 0) {
                throw new IllegalArgumentException("ride-dispatch.rate-limit.daily-llm-calls 不能是负数");
            }
        }

        private static void requirePositive(String name, int capacity, double perSecond) {
            if (capacity <= 0 || perSecond <= 0) {
                throw new IllegalArgumentException("ride-dispatch.rate-limit." + name
                        + "-capacity 和 " + name + "-per-second 必须大于 0（yml 里是不是漏写了？）");
            }
        }
    }

    public String geoKey(ServiceType serviceType) {
        return geoKeyPrefix + serviceType.getCode();
    }
}
