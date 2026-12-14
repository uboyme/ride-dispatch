package com.caojie.ridedispatch.assistant.session;

import com.caojie.ridedispatch.assistant.amap.Place;

import java.util.List;

// 一段叫车对话目前知道了什么。不可变：每说一句话，生成一个新的 Session 存回去
public record Session(
        Place from,
        Place to,
        Slot choosingFor,
        List<Place> choices,
        String cardId,
        Slot asking          // 助手上一句问的是起点还是终点；没在问就是 null。给模型当上下文用
) {
    public static Session empty() {
        return new Session(null, null, null, List.of(), null, null);
    }

    public Session withFrom(Place p) { return new Session(p, to, null, List.of(), null, null); }

    public Session withTo(Place p) { return new Session(from, p, null, List.of(), null, null); }

    public Session askChoice(Slot slot, List<Place> candidates) {
        return new Session(from, to, slot, candidates, null, null);
    }

    public Session withCard(String id) { return new Session(from, to, null, List.of(), id, null); }

    public Session asking(Slot slot) { return new Session(from, to, null, List.of(), cardId, slot); }

    public boolean complete() { return from != null && to != null; }
}