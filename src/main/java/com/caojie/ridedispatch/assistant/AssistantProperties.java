package com.caojie.ridedispatch.assistant;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

// 叫车助手的运行参数
@ConfigurationProperties("assistant")
public record AssistantProperties(
        @DefaultValue("8") int llmMaxConcurrent,         // 同时最多几个请求在等模型
        @DefaultValue("2s") Duration llmAcquireTimeout) { // 名额满了最多等多久，等不到就回"助手有点忙"

    // 第①步的教训：配置漏写或写错时，不能悄悄变成一个不起作用的值。
    // 这里两道防线：漏写用 @DefaultValue 的默认值；写错（比如写成 0）启动就报错
    public AssistantProperties {
        if (llmMaxConcurrent <= 0) {
            throw new IllegalArgumentException("assistant.llm-max-concurrent 必须大于 0");
        }
        if (llmAcquireTimeout == null || llmAcquireTimeout.isNegative()) {
            throw new IllegalArgumentException("assistant.llm-acquire-timeout 不能是负数");
        }
    }
}