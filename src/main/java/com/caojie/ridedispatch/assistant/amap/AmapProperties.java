package com.caojie.ridedispatch.assistant.amap;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

// 高德 Web服务 的配置：Key 从环境变量来，城市和超时写在 yml 里
@ConfigurationProperties("amap")
public record AmapProperties(String webKey, String city, Duration timeout) {}
