package com.caojie.ridedispatch.assistant.intent;

import com.fasterxml.jackson.annotation.JsonPropertyDescription;

import java.util.List;
import java.util.Objects;

// 模型从一句话里提取出来的结构化信息。没提到的字段为 null，不允许模型自己补
public record RideIntent(
        @JsonPropertyDescription("乘客这句话的所有意图，按说的先后；大多数话只有一个")
        List<Intent> intents,

        @JsonPropertyDescription("出发地，保留乘客原话，比如\"国贸\"；没说就是 null")
        String from,

        @JsonPropertyDescription("目的地，保留乘客原话；没说就是 null")
        String to,

        @JsonPropertyDescription("乘客是否要以后才出发，比如\"明天早上8点\"；现在走或没提时间就是 false")
        boolean departLater,

        @JsonPropertyDescription("乘客从候选里选了第几个（从 0 开始）；没在选候选、或者对不上任何一个就是 null")
        Integer choice,

        @JsonPropertyDescription("问平台规则的那部分原话；没问规则就是 null")
        String ruleQuestion
) {
        // 模型给的列表不一定干净，在入口统一整理，后面的代码就不用到处判断：
        // 没填 → 空列表；重复的只留一个；"你好，司机到哪了"这种带了别的意图的，OTHER 不算
        public RideIntent {
                List<Intent> all = intents == null ? List.of()
                        : intents.stream().filter(Objects::nonNull).distinct().toList();
                intents = all.size() > 1 ? all.stream().filter(i -> i != Intent.OTHER).toList() : all;
        }

        public boolean has(Intent intent) {
                return intents.contains(intent);
        }
}
