package com.caojie.ridedispatch.assistant.agent;

import com.caojie.ridedispatch.assistant.rule.RulePassage;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.List;

import static java.util.stream.Collectors.joining;

// 让另一个更强的模型当裁判，拿标准原文逐条核对回答。
// 裁判也会判错，所以每条都要它写理由，最后由人逐条复核
final class AnswerJudge {

    static final String PROMPT = """
        你是质检员，检查网约车助手的回答。给你乘客的问题、标准原文、回答引用的原文和助手的回答。
        只按给出的材料判断，不要用你自己的知识。
        1. correct 填下面四个之一：
           "对"：乘客问的每件事都答到了，和标准原文一致，没有漏掉会影响乘客做决定的条件或例外。
           "缺"：说的内容没有错，但漏答了一件事，或者漏了会影响乘客做决定的条件或例外。
           "错"：有内容和标准原文矛盾，或者答非所问。
           "没答"：只说规则里没有、不清楚，没有给出乘客要的内容。
           先说"规则里没有写"、后面又把规则说对了的，填"缺"。条文号写错了，填"错"。
           只能填这四个，不能填别的。说了没依据的话不影响这一项，写在 unsupported 里。
        2. refused：回答有没有明确说出规则里没有写、没有查到或者不清楚。只对其中一件事这样说，也填 true。
        3. unsupported：列出回答里的事实性说法，凡是标准原文、引用的原文和助手查到的内容里都找不到依据的，逐条照抄。
           换了说法但意思一样的、从原文能直接推出来的，都算有依据。客套话、"规则里没有写"、建议乘客问司机或客服，不算事实性说法。没有就填 []。
        4. reason：一句话说明理由。
        只输出 JSON：{"correct":"","refused":false,"unsupported":[],"reason":""}
        """;

    private static final List<String> LEVELS = List.of("对", "缺", "错", "没答");

    record Verdict(String correct, boolean refused, List<String> unsupported, String reason) {}

    private AnswerJudge() {}

    // gold：标准原文，没有答案的题是空的
    // extra：助手查到的行程情况，或者回答里提到条文号、但没有标编号的原文
    static String input(String question, String gold, List<RulePassage> cited, String extra, String answer) {
        return "【乘客的问题】\n" + question
                + "\n\n【标准原文】\n" + (gold.isEmpty() ? "（规则库里没有这个问题的答案）" : gold)
                + "\n\n【回答引用的原文】\n" + (cited.isEmpty() ? "（没有引用）"
                        : cited.stream().map(p -> "【" + p.title() + "】" + p.text()).collect(joining("\n")))
                + (extra.isEmpty() ? "" : "\n\n【助手查到的其他内容】\n" + extra)
                + "\n\n【助手的回答】\n" + answer;
    }

    // 格式不对就抛出来，报告里单独计数：悄悄当成"对"或"错"，分数就不可信了
    static Verdict parse(String json) {
        int from = json.indexOf('{'), to = json.lastIndexOf('}');   // 有的模型会在外面包一层 ```json
        if (from < 0 || to < from) throw new IllegalArgumentException("裁判没有输出 JSON：" + json);
        JsonNode n;
        try {
            n = JsonMapper.builder().build().readTree(json.substring(from, to + 1));
        } catch (JacksonException e) {
            throw new IllegalArgumentException("裁判输出的 JSON 不合法：" + json, e);
        }
        String correct = n.path("correct").asString("");
        if (!LEVELS.contains(correct) || !n.path("refused").isBoolean() || !n.path("unsupported").isArray()) {
            throw new IllegalArgumentException("裁判输出的格式不对：" + json);
        }
        List<String> unsupported = new ArrayList<>();
        n.path("unsupported").forEach(x -> unsupported.add(x.asString("")));
        return new Verdict(correct, n.path("refused").asBoolean(), unsupported, n.path("reason").asString(""));
    }
}
