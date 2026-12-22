package com.caojie.ridedispatch.assistant.session;

import com.caojie.ridedispatch.assistant.amap.Place;
import com.caojie.ridedispatch.enums.ServiceType;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AssistantStoreTest {

    @Autowired
    private AssistantStore store;

    // 用一个不会和真实乘客冲突的 id
    private static final long PASSENGER = 999_001L;

    private final Place guomao = new Place("国贸商城", "北京市朝阳区", 116.459288, 39.910882);
    private final Place wangjing = new Place("望京SOHO", "北京市朝阳区", 116.4806, 39.9965);

    @Test
    void sessionRoundTrip() {
        Session s = Session.empty().withTo(wangjing).withFrom(guomao);
        store.saveSession(PASSENGER, s);
        assertThat(store.loadSession(PASSENGER)).isEqualTo(s);

        store.clearSession(PASSENGER);
        // 每个空会话的 id 都是新生成的，不能直接比相等：内容要是空的，id 要换新
        Session cleared = store.loadSession(PASSENGER);
        assertThat(cleared).usingRecursiveComparison().ignoringFields("id").isEqualTo(Session.empty());
        assertThat(cleared.id()).isNotEqualTo(s.id());
    }

    @Test
    void cardRoundTrip() {
        ConfirmCard card = new ConfirmCard("test-card-1", PASSENGER, guomao, wangjing,
                ServiceType.EXPRESS, 13.8, new BigDecimal("38"), 12, 600,
                Instant.now().plus(5, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.MILLIS));
        store.saveCard(card);
        assertThat(store.loadCard("test-card-1")).contains(card);
        assertThat(store.loadCard("no-such-card")).isEmpty();
    }
}
