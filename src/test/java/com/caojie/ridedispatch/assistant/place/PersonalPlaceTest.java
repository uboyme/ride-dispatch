package com.caojie.ridedispatch.assistant.place;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class PersonalPlaceTest {

    @ParameterizedTest
    @ValueSource(strings = {"家", "回家", "我家", "家里", "回我家", "公司", "去公司", "我们公司", "我的公司",
            "公司那边", "单位", "学校", "宿舍", "老地方", "去老地方", "回 家",
            "去我妈家", "回我爸妈家", "朋友家", "去我男朋友家", "姥姥家里", "我妈的家"})
    void personalPlaces(String words) {
        assertThat(PersonalPlace.matches(words)).isTrue();
    }

    // 带了具体名称的不能误伤；"我这里"归 SelfLocation 管
    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "小米公司", "我家楼下的星巴克", "宜家", "家乐福", "全家便利店", "公司旁边的地铁站",
            "北京大学学校东门", "单位大院小区", "老地方火锅", "国贸", "我这里",
            "如家酒店", "全家", "我妈家楼下的超市", "朋友家附近的地铁站"})
    void realPlaces(String words) {
        assertThat(PersonalPlace.matches(words)).isFalse();
    }
}
