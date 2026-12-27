package com.caojie.ridedispatch.assistant.stats;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.math.BigDecimal;
import java.math.RoundingMode;

// 模型价格：每百万 token 多少元。写在 yml 里，换模型或者调价时只改配置
@ConfigurationProperties("assistant.price")
public record LlmPrice(BigDecimal inputPerMillion, BigDecimal outputPerMillion) {

    private static final BigDecimal MILLION = BigDecimal.valueOf(1_000_000);

    public BigDecimal yuan(long inputTokens, long outputTokens) {
        return inputPerMillion.multiply(BigDecimal.valueOf(inputTokens))
                .add(outputPerMillion.multiply(BigDecimal.valueOf(outputTokens)))
                .divide(MILLION, 4, RoundingMode.HALF_UP);
    }
}