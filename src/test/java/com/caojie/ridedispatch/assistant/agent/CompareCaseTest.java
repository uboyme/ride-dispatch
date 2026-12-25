package com.caojie.ridedispatch.assistant.agent;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

// 题目和判分本身也要测，不调模型
class CompareCaseTest {

    static List<CompareCase> load() throws IOException {
        try (InputStream in = new ClassPathResource("eval/compare-cases.json").getInputStream()) {
            return JsonMapper.builder().build().readValue(in, new TypeReference<List<CompareCase>>() {});
        }
    }

    @Test
    void idealAnswersPassAndEmptyAnswersFail() throws IOException {
        List<CompareCase> cases = load();
        assertThat(cases).hasSize(20).extracting(CompareCase::id).doesNotHaveDuplicates();
        assertThat(cases).filteredOn(c -> c.group().equals("并列")).hasSize(10);
        for (CompareCase c : cases) {
            assertThat(c.complete(c.ideal())).as(c.id() + " 的标准回答没通过自己的判分").isTrue();
            assertThat(c.complete("好的")).as(c.id() + " 的判分太松").isFalse();
            assertThat(c.complete(ReActAgent.DEGRADED)).as(c.id() + "：降级回复不能算答全").isFalse();
        }
    }
}
