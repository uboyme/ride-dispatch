package com.caojie.ridedispatch.assistant.place;

import com.caojie.ridedispatch.assistant.amap.Place;

import java.util.List;

// 查地点的三种结局。sealed：只允许这三种，调用方用 switch 处理时漏写一种，编译器会报错
public sealed interface Resolution {

    // 定下来了：候选都挤在一起，直接用第一个
    record Resolved(Place place) implements Resolution {}

    // 要乘客选：候选分散在不同地方，给几个确实不同的选项
    record NeedChoice(List<Place> choices) implements Resolution {}

    // 找不到：高德没有结果
    record NotFound() implements Resolution {}
}
