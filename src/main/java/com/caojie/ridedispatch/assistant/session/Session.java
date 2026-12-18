package com.caojie.ridedispatch.assistant.session;

import com.caojie.ridedispatch.assistant.amap.Place;

import java.util.List;
import java.util.UUID;

public record Session(
        String id,           // 一次叫车对话的 id：新会话生成，下单后会话清空，下次再生成新的
        Place from,
        Place to,
        Slot choosingFor,
        List<Place> choices,
        String cardId,
        Slot asking,
        String pendingTo     // 第一句里提到、还没来得及处理的终点原话；起点定了再接着处理
) {
    public static Session empty() {
        return new Session(UUID.randomUUID().toString(), null, null, null, List.of(), null, null, null);
    }

    public Session withFrom(Place p) { return new Session(id, p, to, null, List.of(), null, null, pendingTo); }

    public Session withTo(Place p) { return new Session(id, from, p, null, List.of(), null, null, null); }

    public Session askChoice(Slot slot, List<Place> c) { return new Session(id, from, to, slot, c, null, null, pendingTo); }

    public Session withCard(String cardId) { return new Session(id, from, to, null, List.of(), cardId, null, null); }

    public Session asking(Slot slot) { return new Session(id, from, to, null, List.of(), cardId, slot, pendingTo); }

    public Session rememberTo(String words) { return new Session(id, from, to, choosingFor, choices, cardId, asking, words); }

    public Session forgetPendingTo() { return new Session(id, from, to, choosingFor, choices, cardId, asking, null); }

    public boolean complete() { return from != null && to != null; }
}
