package com.caojie.ridedispatch.assistant.intent;

import com.caojie.ridedispatch.assistant.session.Slot;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.assertj.core.api.Assertions.assertThat;

// 调真实模型。这几句覆盖了五类典型说法，D4 会扩成正式的评测集
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@EnabledIfEnvironmentVariable(named = "DASHSCOPE_API_KEY", matches = ".+")
class IntentExtractorTest {

    @Autowired
    private IntentExtractor extractor;

    @Test
    void fullTrip() {
        RideIntent r = show("从国贸到望京");
        assertThat(r.intent()).isEqualTo(Intent.CALL_RIDE);
        assertThat(r.from()).contains("国贸");
        assertThat(r.to()).contains("望京");
    }

    @Test
    void missingStartIsNull() {
        RideIntent r = show("我要去望京");
        assertThat(r.intent()).isEqualTo(Intent.CALL_RIDE);
        assertThat(r.from()).isNull();   // 不允许模型自己补起点
    }

    @Test
    void laterTripIsDetected() {
        RideIntent r = show("明天早上8点从国贸去首都机场");
        assertThat(r.departLater()).isTrue();
    }

    @Test
    void ruleQuestionIsNotARide() {
        assertThat(show("现在取消订单要扣钱吗").intent()).isEqualTo(Intent.ASK_RULE);
    }

    @Test
    void unrelatedIsOther() {
        assertThat(show("今天天气怎么样").intent()).isEqualTo(Intent.OTHER);
    }

    @Test
    void bareDestinationAnswersTheQuestion() {
        RideIntent r = extractor.extract("望京", Slot.TO);
        System.out.println("（问：要去哪里？）望京  →  " + r);
        assertThat(r.intent()).isEqualTo(Intent.CALL_RIDE);
        assertThat(r.to()).contains("望京");
    }

    @Test
    void bareStartAnswersTheQuestion() {
        RideIntent r = extractor.extract("国贸", Slot.FROM);
        assertThat(r.intent()).isEqualTo(Intent.CALL_RIDE);
        assertThat(r.from()).contains("国贸");
    }

    private RideIntent show(String text) {
        RideIntent r = extractor.extract(text, null);
        System.out.println(text + "  →  " + r);
        return r;
    }
}
