package com.caojie.ridedispatch.assistant.rule;

import com.caojie.ridedispatch.assistant.fare.FareProperties;
import com.caojie.ridedispatch.config.RideDispatchProperties;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.util.List;

// 规则检索的题目，以及不启动 Spring 就能拿到的规则库
final class RuleCases {

    private RuleCases() {}

    static List<RetrievalScore.Case> load(String file) throws IOException {
        try (InputStream in = RuleCases.class.getResourceAsStream("/eval/" + file)) {
            return JsonMapper.builder().build().readValue(in, new TypeReference<List<RetrievalScore.Case>>() {});
        }
    }

    // 取消费可以自己指定：用来证明规则里的数字来自配置
    static RuleLibrary library(String cancelFee) throws IOException {
        return new RuleLibrary(
                new RideDispatchProperties(new BigDecimal(cancelFee), 3, 3.0, 10, "driver:geo:", 15, 5, 30, 300, 24, 30, null),
                new FareProperties(new BigDecimal("13.00"), 3, new BigDecimal("2.30"), 1.4, new BigDecimal("1.5")));
    }
}
