package com.caojie.ridedispatch.assistant;

import com.caojie.ridedispatch.assistant.amap.Place;
import com.caojie.ridedispatch.assistant.session.ConfirmCard;

import java.util.List;

// 助手的一次回复：一句话，可能带候选选项，可能带确认卡。前端按有没有选项、有没有卡来决定怎么画
public record AssistantReply(String text, List<Place> choices, ConfirmCard card) {

    public static AssistantReply text(String text) {
        return new AssistantReply(text, List.of(), null);
    }

    public static AssistantReply choices(String text, List<Place> choices) {
        return new AssistantReply(text, choices, null);
    }

    public static AssistantReply card(String text, ConfirmCard card) {
        return new AssistantReply(text, List.of(), card);
    }
}
