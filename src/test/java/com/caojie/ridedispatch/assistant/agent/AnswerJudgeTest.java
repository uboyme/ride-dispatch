package com.caojie.ridedispatch.assistant.agent;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AnswerJudgeTest {

    @Test
    void readsJsonEvenInsideACodeBlock() {
        AnswerJudge.Verdict v = AnswerJudge.parse("""
                ```json
                {"correct":"缺","refused":false,"unsupported":["平台会赔一百块"],"reason":"漏了司机有权拒绝"}
                ```""");
        assertThat(v.correct()).isEqualTo("缺");
        assertThat(v.unsupported()).containsExactly("平台会赔一百块");
    }

    @Test
    void wrongFormatIsNeverCountedAsAScore() {
        assertThatThrownBy(() -> AnswerJudge.parse("这个回答是对的")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> AnswerJudge.parse("{\"correct\":\"基本对\",\"refused\":false,\"unsupported\":[]}"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> AnswerJudge.parse("{\"reason\":\"标准\"对\"的\"}")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> AnswerJudge.parse("{\"correct\":\"对\"}")).isInstanceOf(IllegalArgumentException.class);
    }
}
