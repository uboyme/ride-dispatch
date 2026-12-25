package com.caojie.ridedispatch.assistant.agent;

import java.util.List;
import java.util.regex.Pattern;

// 工作流和 ReAct 对比用的一道题。scene：行程处于什么状态，见 CompareEvalTest。
// must：每个要点一条正则，全部命中才算答全；mustNot：出现就算答错（比如司机已经到了还说不收费）。
// ideal：一句标准回答，只用来检查 must / mustNot 写得对不对，不给模型看
record CompareCase(String id, String group, String scene, String text,
                   List<String> must, List<String> mustNot, String ideal) {

    int hits(String answer) {
        return (int) must.stream().filter(p -> Pattern.compile(p).matcher(answer).find()).count();
    }

    boolean wrong(String answer) {
        return mustNot.stream().anyMatch(p -> Pattern.compile(p).matcher(answer).find());
    }

    boolean complete(String answer) {
        return hits(answer) == must.size() && !wrong(answer);
    }
}
