package com.caojie.ridedispatch.assistant;

// 对话每进入一个阶段就通知一声。流式接口用它推事件，普通接口传 NONE 什么也不做
@FunctionalInterface
public interface ChatProgress {

    void stage(String text);

    ChatProgress NONE = text -> {};
}
