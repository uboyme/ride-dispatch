package com.caojie.ridedispatch.assistant.agent;

import com.caojie.ridedispatch.assistant.rule.RulePassage;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class CitationsTest {

    private static final RulePassage PET = new RulePassage("行李和宠物", "原文一", "平台规则");
    private static final RulePassage LAW = new RulePassage("民法典 第八百二十三条", "原文二", "民法典");
    private static final List<RulePassage> FOUND = List.of(PET, LAW);

    @Test
    void marksAreRemovedAndSourcesListedOnce() {
        Citations.Cited c = Citations.resolve("可以带[1]，要装好[1]。受伤了承运人要赔 [2]。", FOUND);
        assertThat(c.text()).isEqualTo("可以带，要装好。受伤了承运人要赔。");
        assertThat(c.sources()).containsExactly(PET, LAW);
    }

    @Test
    void otherWaysOfWritingMarksAreUnderstood() {
        assertThat(Citations.resolve("要赔[2][1]", FOUND).sources()).containsExactly(LAW, PET);
        assertThat(Citations.resolve("要赔[1, 2]", FOUND).sources()).containsExactly(PET, LAW);
        assertThat(Citations.resolve("要赔【1、2】", FOUND).text()).isEqualTo("要赔");
    }

    @Test
    void madeUpNumbersAreDropped() {
        Citations.Cited c = Citations.resolve("要赔[7]。", FOUND);
        assertThat(c.text()).isEqualTo("要赔。");
        assertThat(c.sources()).isEmpty();
        assertThat(c.unknown()).isEqualTo(1);
    }

    @Test
    void ordinaryBracketsStay() {
        String text = "规则里没有写。可以看【取消订单】这一篇，时间是 [2026年1月1日]。";
        assertThat(Citations.resolve(text, FOUND).text()).isEqualTo(text);
        assertThat(Citations.resolve(text, FOUND).sources()).isEmpty();
    }
}
