package com.caojie.ridedispatch.assistant.rule;

// 查到的一条规则：给模型看，也原样给乘客看。
// title 是标题（"取消订单""民法典 第八百二十三条（运输合同）"），text 是原文，
// source 是出处：法规写全名和版本，平台规则写"平台规则"
public record RulePassage(String title, String text, String source) {}
