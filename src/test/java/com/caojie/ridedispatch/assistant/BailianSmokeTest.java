package com.caojie.ridedispatch.assistant;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.assertj.core.api.Assertions.assertThat;

// 冒烟测试：只验证"Key + 地址 + 模型名"这条链路能通
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@EnabledIfEnvironmentVariable(named = "DASHSCOPE_API_KEY", matches = ".+")
class BailianSmokeTest {

    @Autowired
    private ChatClient.Builder chatClientBuilder;   // Spring AI 根据 yml 自动配好的

    @Test
    void modelReplies() {
        String reply = chatClientBuilder.build()
                .prompt()
                .user("用一句话介绍你自己")
                .call()
                .content();
        System.out.println(reply);
        assertThat(reply).isNotBlank();
    }
}
