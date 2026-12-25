package com.caojie.ridedispatch.assistant.agent;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

// 题目和判分本身也要测，不调模型
class CompareCaseTest {

    // compare-cases：选方案用的 20 道；compare-holdout、holdout2：每改一版之后新写的题，验证改完的版本
    static List<CompareCase> load(String file) throws IOException {
        try (InputStream in = new ClassPathResource("eval/" + file + ".json").getInputStream()) {
            return JsonMapper.builder().build().readValue(in, new TypeReference<List<CompareCase>>() {});
        }
    }

    @Test
    void idealAnswersPassAndEmptyAnswersFail() throws IOException {
        List<CompareCase> cases = new ArrayList<>(load("compare-cases"));
        assertThat(cases).hasSize(20).filteredOn(c -> c.group().equals("并列")).hasSize(10);
        cases.addAll(load("compare-holdout"));
        cases.addAll(load("compare-holdout2"));
        assertThat(cases).hasSize(50).extracting(CompareCase::id).doesNotHaveDuplicates();
        for (CompareCase c : cases) {
            assertThat(c.complete(c.ideal())).as(c.id() + " 的标准回答没通过自己的判分").isTrue();
            assertThat(c.complete("好的")).as(c.id() + " 的判分太松").isFalse();
            assertThat(c.complete(ReActAgent.DEGRADED)).as(c.id() + "：降级回复不能算答全").isFalse();
        }
    }
}
