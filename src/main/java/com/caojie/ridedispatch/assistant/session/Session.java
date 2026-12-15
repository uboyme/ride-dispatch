package com.caojie.ridedispatch.assistant.session;

import com.caojie.ridedispatch.assistant.amap.Place;

import java.util.List;

public record Session(
        Place from,
        Place to,
        Slot choosingFor,
        List<Place> choices,
        String cardId,
        Slot asking,
        String pendingTo     // 第一句里提到、还没来得及处理的终点原话；起点定了再接着处理
) {
    public static Session empty() {
        return new Session(null, null, null, List.of(), null, null, null);
    }

    public Session withFrom(Place p) { return new Session(p, to, null, List.of(), null, null, pendingTo); }

    public Session withTo(Place p) { return new Session(from, p, null, List.of(), null, null, null); }

    public Session askChoice(Slot slot, List<Place> c) { return new Session(from, to, slot, c, null, null, pendingTo); }

    public Session withCard(String id) { return new Session(from, to, null, List.of(), id, null, null); }

    public Session asking(Slot slot) { return new Session(from, to, null, List.of(), cardId, slot, pendingTo); }

    public Session rememberTo(String words) { return new Session(from, to, choosingFor, choices, cardId, asking, words); }

    public Session forgetPendingTo() { return new Session(from, to, choosingFor, choices, cardId, asking, null); }

    public boolean complete() { return from != null && to != null; }
}
