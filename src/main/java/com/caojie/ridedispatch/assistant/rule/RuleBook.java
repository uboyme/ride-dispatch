package com.caojie.ridedispatch.assistant.rule;

import java.util.List;

// 查平台规则。现在按关键词匹配，D10 换成向量检索，调用方不用改
public interface RuleBook {
    // 返回最相关的几条规则原文；没有相关的返回空列表
    List<String> search(String question);
}