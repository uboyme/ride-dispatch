package com.caojie.ridedispatch.assistant.fare;

import java.math.BigDecimal;

import org.springframework.boot.context.properties.ConfigurationProperties;

// 计价参数：运营会调，所以放配置
@ConfigurationProperties("fare")
public record FareProperties(
        BigDecimal baseFare,          // 起步价
        double baseKm,                // 起步价包含的公里数
        BigDecimal perKm,             // 超出部分每公里单价
        double detourFactor,          // 绕路系数：道路距离 ≈ 直线距离 × 这个数
        BigDecimal premiumMultiplier  // 专车倍率
) {}
