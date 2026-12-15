package com.caojie.ridedispatch.assistant;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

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
}
