package com.caojie.ridedispatch.assistant.place;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class SelfLocationTest {

    @ParameterizedTest
    @ValueSource(strings = {"我这里", "我这儿", "这里", "我这", "当前位置", "我的位置", "定位的位置", "我 这里"})
    void selfLocationWords(String words) {
        assertThat(SelfLocation.matches(words)).isTrue();
    }

    // 带了地名的不能误伤
    @ParameterizedTest
    @ValueSource(strings = {"西单这边", "国贸", "这里的望京SOHO", "我家", "王府井"})
    void realPlaces(String words) {
        assertThat(SelfLocation.matches(words)).isFalse();
    }
}
