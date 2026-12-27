package com.caojie.ridedispatch.assistant.stats;

import lombok.Data;

// 汇总 SQL 的一行结果，字段名和 SQL 里的别名对应（下划线转驼峰）
@Data
public class StatsSummary {
    private long turns;
    private long sessions;
    private long carded;
    private long ordered;
    private long modelTurns;
    private double avgMs;
    private long inputTokens;
    private long outputTokens;
}
