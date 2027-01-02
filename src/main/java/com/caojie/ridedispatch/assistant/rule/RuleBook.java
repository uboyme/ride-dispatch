package com.caojie.ridedispatch.assistant.rule;

import java.util.List;

// 查规则：平台自己的规则，加上国家法规。调用方只管问，不用知道里面是怎么查的
public interface RuleBook {
    // 返回最相关的几条规则原文，最相关的在最前面；没有相关的返回空列表
    List<RulePassage> search(String question);
}