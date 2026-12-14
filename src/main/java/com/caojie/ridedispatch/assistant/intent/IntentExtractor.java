package com.caojie.ridedispatch.assistant.intent;

import com.caojie.ridedispatch.assistant.session.Slot;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.stereotype.Component;

// 把乘客的一句话变成 RideIntent。只做"听懂"，不查地图、不下单
@Component
public class IntentExtractor {


    // 提示词的版本号：以后改提示词就升版本，D4 的 trace 和评测会记下是哪个版本，
    // 才能回答"准确率变化是不是改提示词带来的"
    public static final String PROMPT_VERSION = "intent-v2";   // ← 改了提示词，版本号跟着升

    private static final String SYSTEM_PROMPT = """
        你是网约车平台的叫车助手，只负责理解乘客这一句话，不负责回答。
        规则：
        1. 地点保留乘客原话，不要改写、补全或猜测具体位置。
        2. 乘客没说的信息填 null，不要根据常识补充。
        3. "我这里""当前位置"这类说法，当作没说出发地，填 null。
        4. 和叫车、订单、平台规则都无关的话，意图填 OTHER。
        5. 如果给出了"助手刚问的问题"，乘客的话是在回答它：只说了一个地名时，意图是 CALL_RIDE，
           把地名填进被问的那个字段（问出发地就填 from，问目的地就填 to）。
        """;

    private final ChatClient chatClient;

    public IntentExtractor(ChatClient.Builder builder) {
        this.chatClient = builder.defaultSystem(SYSTEM_PROMPT).build();
    }

    // asking：助手上一句问的是哪个空，没在问就传 null
    public RideIntent extract(String userText, Slot asking) {
        String question = switch (asking) {
            case FROM -> "从哪里出发？";
            case TO -> "要去哪里？";
            case null -> null;
        };
        String content = question == null
                ? userText
                : "助手刚问的问题：" + question + "\n乘客的回答：" + userText;
        return chatClient.prompt()
                .user(content)
                .call()
                .entity(RideIntent.class);
    }
}