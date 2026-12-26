package com.caojie.ridedispatch.assistant;

import com.caojie.ridedispatch.assistant.amap.Place;
import com.caojie.ridedispatch.assistant.session.ConfirmCard;
import com.caojie.ridedispatch.config.RideDispatchProperties;
import com.caojie.ridedispatch.enums.ServiceType;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class CardTextTest {

    // 和 application.yml 一致的关键值：派单半径 3 公里、5 分钟放弃；其余参数这里用不到
    private final RideDispatchProperties props = new RideDispatchProperties(
            new BigDecimal("5.00"), 3, 3.0, 10, "driver:geo:", 15, 5, 30, 300, 24, 30, null);

    private final Place guomao = new Place("国贸商城", "北京市朝阳区", 116.459288, 39.910882);
    private final Place wangjing = new Place("望京SOHO", "北京市朝阳区", 116.4806, 39.9965);

    private ConfirmCard card(int nearby) {
        return new ConfirmCard("c1", 1L, guomao, wangjing, ServiceType.EXPRESS,
                13.8, new BigDecimal("38"), nearby, nearby > 0 ? 600 : null, Instant.now());
    }

    @Test
    void driversNearbyJustAsksToConfirm() {
        assertThat(AssistantService.cardText(card(12), props)).isEqualTo("确认一下行程：");
    }

    @Test
    void noDriversWarnsBeforeOrdering() {
        String text = AssistantService.cardText(card(0), props);
        System.out.println(text);
        assertThat(text)
                .contains("附近 3 公里内")      // 不能是 "3.0 公里"
                .contains("5 分钟内")
                .contains("不收费")
                .startsWith("可以下单")          // 先说能不能下单，不然读起来像此路不通
                .endsWith("确认一下行程：");
    }

    @Test
    void sameTripSaysHowToOrderAndHowManyDrivers() {
        assertThat(AssistantService.sameTripText(card(12), props)).contains("点“确认叫车”", "12 位", "600 米");
        assertThat(AssistantService.sameTripText(card(20), props)).contains("20 位以上");   // 最多只数到 20
        assertThat(AssistantService.sameTripText(card(0), props)).contains("可以下单");
    }
}
