package com.caojie.ridedispatch.assistant.agent;

import java.math.BigDecimal;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

// 评测用：回答里有没有在工具结果里找不到的数字。只统计，不拦截。
// 曾经用在线上拦截，结果误伤了模型算对的数字，线上改成只拦"没查就说数字"（ReActAgent.madeUpNumber）。
// 只管阿拉伯数字：写成"三块钱"、或者"司机马上到"这种不带数字的瞎话，这里看不出来
final class NumberCheck {

    private static final Pattern NUMBER = Pattern.compile("[0-9]+(?:\\.[0-9]+)?");

    private NumberCheck() {}

    // facts：这一轮所有工具返回的文字，一次都没查过就是空的
    static boolean grounded(String answer, String question, String facts) {
        Set<BigDecimal> said = numbers(answer);
        if (said.isEmpty()) return true;
        // 一次都没查，就不该有任何数字。乘客问"是不是要收 5 块"、模型没查就附和"是的，收 5 元"，也算没有出处
        if (facts.isBlank()) return false;
        Set<BigDecimal> known = numbers(facts + " " + question);
        return known.containsAll(said);
    }

    // 去掉末尾的 0 再比："5.00" 和 "5" 是同一个数
    private static Set<BigDecimal> numbers(String s) {
        return s == null ? Set.of() : NUMBER.matcher(s).results()
                .map(m -> new BigDecimal(m.group()).stripTrailingZeros())
                .collect(Collectors.toSet());
    }
}