package com.caojie.ridedispatch.assistant.agent;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class NumberCheckTest {

    private static final String FACTS = "离你约 1.8 公里，大约 5 分钟到。\n现在取消要收 5.00 元。";

    private static boolean ok(String answer, String question, String facts) {
        return NumberCheck.grounded(answer, question, facts);
    }

    @Test
    void numbersFromToolsPass() {
        assertThat(ok("司机还有1.8公里，5分钟到，现在取消收5元", "司机到哪了", FACTS)).isTrue();   // 5.00 和 5 是同一个数
    }

    @Test
    void changedNumberIsCaught() {
        assertThat(ok("司机还有2.3公里", "司机到哪了", FACTS)).isFalse();
        assertThat(ok("还有18公里", "司机到哪了", FACTS)).isFalse();   // 按整个数比，1.8 不能当成 18
    }

    @Test
    void anyNumberWithoutLookingUpIsCaught() {
        assertThat(ok("取消要收3元", "取消要钱吗", "")).isFalse();
        // 顺着乘客的话说也不行：数字在原话里，但它根本没查
        assertThat(ok("是的，收5元", "取消是不是要收5块", "")).isFalse();
    }

    @Test
    void numberTheSpeakerMentionedIsFineAfterLookingUp() {
        assertThat(ok("等10分钟再取消的话要收5元", "等10分钟再取消收钱吗", FACTS)).isTrue();
    }

    @Test
    void answersWithoutNumbersAreNotBlocked() {
        assertThat(ok("我只能帮忙叫车相关的事。", "今天天气怎么样", "")).isTrue();
        assertThat(ok(null, "在吗", "")).isTrue();
    }

    @Test
    void knownGaps() {
        // 拦不住的写在测试里，免得以后以为这里全管了
        assertThat(ok("取消要收三块钱", "取消要钱吗", "")).isTrue();
        assertThat(ok("1800米", "司机到哪了", FACTS)).isFalse();   // 换算过单位，意思对也会打回，多花一轮
    }
}
