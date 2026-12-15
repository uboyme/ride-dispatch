package com.caojie.ridedispatch.assistant.intent;

import com.fasterxml.jackson.annotation.JsonPropertyDescription;

// 模型从一句话里提取出来的结构化信息。没提到的字段为 null，不允许模型自己补
public record RideIntent(
        @JsonPropertyDescription("乘客意图")
        Intent intent,

        @JsonPropertyDescription("出发地，保留乘客原话，比如\"国贸\"；没说就是 null")
        String from,

        @JsonPropertyDescription("目的地，保留乘客原话；没说就是 null")
        String to,

        @JsonPropertyDescription("乘客是否要以后才出发，比如\"明天早上8点\"；现在走或没提时间就是 false")
        boolean departLater,

        @JsonPropertyDescription("乘客从候选里选了第几个（从 0 开始）；没在选候选、或者对不上任何一个就是 null")
        Integer choice
) {}
