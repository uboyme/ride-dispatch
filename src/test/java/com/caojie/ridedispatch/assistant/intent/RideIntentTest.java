package com.caojie.ridedispatch.assistant.intent;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

// 模型给的意图列表在入口整理一次。用真实的 JSON 解析来测：线上就是这么来的
class RideIntentTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static RideIntent parse(String intents) {
        return JSON.readValue("{\"intents\":" + intents + ",\"departLater\":false}", RideIntent.class);
    }

    @Test
    void duplicatesAreRemovedAndOrderIsKept() {
        assertThat(parse("[\"ASK_RULE\",\"ASK_PROGRESS\",\"ASK_RULE\"]").intents())
                .containsExactly(Intent.ASK_RULE, Intent.ASK_PROGRESS);
    }

    @Test
    void otherIsDroppedWhenThereIsARealIntent() {
        // "你好，司机到哪了"
        assertThat(parse("[\"OTHER\",\"ASK_PROGRESS\"]").intents()).containsExactly(Intent.ASK_PROGRESS);
        assertThat(parse("[\"OTHER\"]").intents()).containsExactly(Intent.OTHER);
    }

    @Test
    void missingListBecomesEmpty() {
        assertThat(parse("null").intents()).isEmpty();
        assertThat(parse("[null]").intents()).isEmpty();
    }
}
