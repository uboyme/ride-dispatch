package com.caojie.ridedispatch.assistant;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

@Slf4j
@Configuration
public class AssistantConfig {

    // 流式对话专用线程池。大小就是"允许同时进行多少个对话"：
    // 线程大部分时间在等模型返回，但模型接口有并发上限，服务器只有 2 核 2G，所以必须有上限。
    // 满了直接拒绝（AbortPolicy），由接口回复"助手有点忙"，不让用户在队列里无限等
    @Bean(destroyMethod = "shutdown")
    public ThreadPoolExecutor assistantExecutor() {
        return new ThreadPoolExecutor(
                4,                                   // 核心线程：平时保持的并发对话数
                8,                                   // 最大线程：队列满了才会扩到这么多
                60, TimeUnit.SECONDS,                // 多出来的线程空闲 60 秒就回收
                new ArrayBlockingQueue<>(20),        // 有界队列：最多 20 个对话排队
                Thread.ofPlatform().name("assistant-", 0).factory(),   // 线程名带前缀，日志里一眼认出
                new ThreadPoolExecutor.AbortPolicy());                 // 满了抛 RejectedExecutionException
    }

    // 模型调用的熔断器：最近大面积失败时暂停调用、立即失败，过一会儿派少量请求试探
    @Bean
    public CircuitBreaker llmCircuitBreaker() {
        CircuitBreakerConfig config = CircuitBreakerConfig.custom()
                // 按"最近 10 次调用"统计（演示流量小，按时间窗口统计可能半天凑不够样本）
                .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
                .slidingWindowSize(10)
                // 至少统计满 5 次才判断：刚启动时偶尔错 1 次不至于直接跳闸
                .minimumNumberOfCalls(5)
                .failureRateThreshold(50)
                // 打开 30 秒：百炼故障、Key 失效一般不是几秒能好的，频繁试探只是让乘客白等
                .waitDurationInOpenState(Duration.ofSeconds(30))
                // 半开时只放 2 个请求去试探，都成功才恢复
                .permittedNumberOfCallsInHalfOpenState(2)
                // 30 秒后自动转半开，不等有请求进来。必须打开：状态接口报"不可用"时页面直接显示表单，
                // 没人再调助手；不自动转的话，熔断器会一直停在打开状态，永远恢复不了
                .automaticTransitionFromOpenToHalfOpenEnabled(true)
                .build();
        CircuitBreaker breaker = CircuitBreaker.of("llm", config);
        breaker.getEventPublisher().onStateTransition(e ->
                log.warn("模型熔断器状态变化：{}", e.getStateTransition()));
        return breaker;
    }
}
