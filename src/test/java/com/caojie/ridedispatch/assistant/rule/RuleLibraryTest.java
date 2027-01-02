package com.caojie.ridedispatch.assistant.rule;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RuleLibraryTest {

    @Test
    void numbersComeFromConfig() throws IOException {
        // 线上取消费是 5 元，这里故意配成 8 元
        assertThat(text(RuleCases.library("8.00"), "取消订单/司机接单以后")).contains("满 3 分钟再取消收 8 元");
        assertThat(text(RuleCases.library("5.00"), "快车计价/超出起步里程")).contains("每公里 2.3 元", "大约 29 元");
        assertThat(text(RuleCases.library("5.00"), "专车计价/专车价格")).contains("1.5 倍", "快车大约 29 元，专车大约 44 元");
    }

    @Test
    void noPlaceholderIsLeft() throws IOException {
        assertThat(RuleCases.library("5.00").chunks()).hasSizeGreaterThan(400)
                .noneMatch(c -> c.withTitle().contains("{{"));
    }

    // 改了规则的标题，题目里的标准答案也要跟着改，不然会一直算它没查到
    @Test
    void everyExpectedChunkExists() throws IOException {
        Set<String> ids = RuleCases.library("5.00").chunks().stream().map(RuleChunk::id).collect(Collectors.toSet());
        List<RetrievalScore.Case> cases = RuleCases.load("rule-cases.json");
        assertThat(cases).hasSizeGreaterThan(100).allSatisfy(c -> c.expect().forEach(need ->
                assertThat(ids).containsAll(List.of(need.split("\\|")))));
    }

    @Test
    void splitsByHeadingEvenWithWindowsLineEndings() {
        assertThat(RuleLibrary.split("# 取消\r\n\r\n## 接单前\r\n不收费。\r\n\r\n## 接单后\r\n第一行\r\n第二行\r\n"))
                .containsExactly(new RuleChunk("取消", "接单前", "不收费。", "平台规则"),
                        new RuleChunk("取消", "接单后", "第一行\n第二行", "平台规则"));
    }

    @Test
    void lawsCarryTheirVersion() throws IOException {
        RuleChunk article = RuleCases.library("5.00").chunks().stream()
                .filter(c -> c.id().equals("网约车管理办法/第二十五条（网约车经营行为）")).findFirst().orElseThrow();
        assertThat(article.text()).contains("故意绕道行驶");
        assertThat(article.source()).contains("2022年11月30日修正");
    }

    @Test
    void brokenDocumentsFailAtStartup() {
        assertThatThrownBy(() -> RuleLibrary.split("没有标题\n## 小节\n正文")).hasMessageContaining("必须是 # 标题");
        assertThatThrownBy(() -> RuleLibrary.split("# 取消\n## 空的\n\n## 下一节\n正文")).hasMessageContaining("没有正文");
    }

    private static String text(RuleLibrary library, String id) {
        return library.chunks().stream().filter(c -> c.id().equals(id)).findFirst().orElseThrow().text();
    }

    @Test
    void lawsAreSearchedInPassengersWordsButShownAsWritten() throws IOException {
        RuleChunk law = RuleCases.library("5.00").chunks().stream()
                .filter(c -> c.id().startsWith("民法典/第八百二十三条")).findFirst().orElseThrow();
        assertThat(law.withTitle()).contains("平台和司机", "乘客").doesNotContain("承运人", "旅客");
        assertThat(law.text()).contains("承运人", "旅客");
    }
}
