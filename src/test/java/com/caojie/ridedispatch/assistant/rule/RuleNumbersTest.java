package com.caojie.ridedispatch.assistant.rule;

import com.caojie.ridedispatch.assistant.fare.FareProperties;
import com.caojie.ridedispatch.config.RideDispatchProperties;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RuleNumbersTest {

    private final RuleNumbers numbers = new RuleNumbers(
            new RideDispatchProperties(new BigDecimal("5.00"), 3, 3.0, 10, "driver:geo:", 15, 5, 30, 300, 24, 30, null),
            new FareProperties(new BigDecimal("13.00"), 3, new BigDecimal("2.30"), 1.4, new BigDecimal("1.5")));

    @Test
    void fillsWithoutTrailingZeros() {
        assertThat(numbers.fill("收 {{cancelFee}} 元，{{lostMinutes}} 分钟")).isEqualTo("收 5 元，5 分钟");
        assertThat(numbers.fill("起步 {{premiumBase}} 元")).isEqualTo("起步 19.5 元");
    }

    @Test
    void unknownPlaceholderFails() {
        assertThatThrownBy(() -> numbers.fill("收 {{cancelFe}} 元")).hasMessageContaining("{{cancelFe}}");
    }
}
