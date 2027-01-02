package com.caojie.ridedispatch.assistant.rule;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

// 规则检索的配置，和聊天用同一个百炼 Key
@ConfigurationProperties("assistant.rag")
public record RagProperties(String apiKey, String baseUrl, String embeddingModel, String rerankModel, Duration timeout) {}