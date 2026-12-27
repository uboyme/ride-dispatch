package com.caojie.ridedispatch.assistant.stats;

import java.math.BigDecimal;
import java.util.List;

// 助手看板的数据：最近 days 天的线上对话。全是汇总数字，没有乘客说的话，所以可以公开
public record AssistantStats(
        long generatedAt,
        int days,
        long turns,          // 说了多少句（点候选也算一句）
        Funnel funnel,
        long avgMs,          // 平均多久回复，只算调了模型的
        long p95Ms,          // 95% 的回复比这个快
        BigDecimal costYuan, // 模型一共花了多少钱
        List<OutcomeCount> outcomes,
        List<DaySessions> daily) {

    // 转化漏斗，单位是"一次叫车对话"（从第一句到下单或放弃）
    public record Funnel(long sessions, long carded, long ordered) {}
}
