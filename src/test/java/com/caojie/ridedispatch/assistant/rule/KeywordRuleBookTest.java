package com.caojie.ridedispatch.assistant.rule;

import com.caojie.ridedispatch.assistant.fare.FareProperties;
import com.caojie.ridedispatch.config.RideDispatchProperties;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

class KeywordRuleBookTest {

    // 取消费故意写成 8 元（线上是 5）：证明规则里的数字来自配置，不是写死的
    private final RuleBook book = new KeywordRuleBook(
            new RideDispatchProperties(new BigDecimal("8.00"), 3, 3.0, 10, "driver:geo:", 15, 5, 30, 300, 24, 30, null),
            new FareProperties(new BigDecimal("13.00"), 3, new BigDecimal("2.30"), 1.4, new BigDecimal("1.5")));

    @Test
    void findsRuleWithNumbersFromConfig() {
        assertThat(book.search("为什么取消要收我钱").get(0)).contains("3 分钟内取消免费", "收 8 元");
        assertThat(book.search("车费怎么算").get(0)).contains("起步价 13 元", "每公里 2.3 元");
    }

    @Test
    void unrelatedQuestionFindsNothing() {
        assertThat(book.search("能带宠物吗")).isEmpty();
        assertThat(book.search(null)).isEmpty();
    }

    @Test
    void returnsAtMostTwo() {
        assertThat(book.search("没司机接单会自动取消吗，车费多少钱，能预约明天吗")).hasSize(2);
    }
}