package com.caojie.ridedispatch.assistant.agent;

import com.caojie.ridedispatch.assistant.rule.RulePassage;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// 回答里的出处编号，比如"可以带猫，要装进航空箱[1]"。
// 模型只写编号，原文由代码按编号取：让模型自己抄法条，可能抄错字，也可能编一条出来
final class Citations {

    // [1]、[1][2]、[1,2]、【1】都认。模型不一定每次都按要求的格式写
    private static final Pattern MARK =
            Pattern.compile("\\s*[\\[【]\\s*(\\d{1,3}(?:\\s*[,，、]\\s*\\d{1,3})*)\\s*[]】]");

    // text：去掉编号、给乘客看的话；sources：引用到的原文；unknown：编出来的编号有几个
    record Cited(String text, List<RulePassage> sources, int unknown) {}

    private Citations() {}

    // found：这一轮真正查到的，编号从 1 开始。不在里面的编号直接丢掉
    static Cited resolve(String text, List<RulePassage> found) {
        Set<RulePassage> sources = new LinkedHashSet<>();   // 同一条引用几次，只列一次
        int unknown = 0;
        Matcher m = MARK.matcher(text);
        while (m.find()) {
            for (String n : m.group(1).split("\\s*[,，、]\\s*")) {
                int id = Integer.parseInt(n);
                if (id >= 1 && id <= found.size()) sources.add(found.get(id - 1));
                else unknown++;
            }
        }
        return new Cited(m.replaceAll("").strip(), List.copyOf(sources), unknown);
    }
}