package com.caojie.ridedispatch.assistant;

import com.caojie.ridedispatch.assistant.amap.Place;
import com.caojie.ridedispatch.assistant.rule.RulePassage;
import com.caojie.ridedispatch.assistant.session.ConfirmCard;
import com.caojie.ridedispatch.assistant.trip.CancelQuote;
import com.caojie.ridedispatch.assistant.trip.TripProgress;

import java.util.List;

// 助手的一次回复：一句话，可能带候选、确认卡、进度、取消卡或规则原文。前端看哪个不为空就画哪个
public record AssistantReply(String text, List<Place> choices, ConfirmCard card,
                             TripProgress progress, CancelQuote cancel, List<RulePassage> sources) {

    public static AssistantReply text(String text) {
        return new AssistantReply(text, List.of(), null, null, null, List.of());
    }

    public static AssistantReply choices(String text, List<Place> choices) {
        return new AssistantReply(text, choices, null, null, null, List.of());
    }

    public static AssistantReply card(String text, ConfirmCard card) {
        return new AssistantReply(text, List.of(), card, null, null, List.of());
    }

    public static AssistantReply progress(String text, TripProgress progress) {
        return answer(text, progress, List.of());
    }

    // 回答问题：可能带这一单的进度，可能带依据的规则原文
    public static AssistantReply answer(String text, TripProgress progress, List<RulePassage> sources) {
        return new AssistantReply(text, List.of(), null, progress, null, sources);
    }

    // 又问又办：把问题的答案放在前面，办事的回复（追问、确认卡、取消卡）放在后面
    public AssistantReply after(AssistantReply answer) {
        return new AssistantReply(answer.text() + "\n" + text, choices, card, answer.progress(), cancel, answer.sources());
    }

    public static AssistantReply cancel(String text, CancelQuote quote) {
        return new AssistantReply(text, List.of(), null, null, quote, List.of());
    }
}