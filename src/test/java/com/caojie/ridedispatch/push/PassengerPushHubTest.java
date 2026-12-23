package com.caojie.ridedispatch.push;

import org.junit.jupiter.api.Test;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class PassengerPushHubTest {

    // 假连接：记下收到了几条、有没有被关掉；fail = true 时模拟"对方已经断开"
    static class FakeEmitter extends SseEmitter {
        final List<Object> sent = new ArrayList<>();
        boolean completed;
        boolean fail;

        @Override
        public void send(SseEventBuilder builder) throws IOException {
            if (fail) throw new IOException("对方已断开");
            sent.add(builder.build());
        }

        @Override
        public void complete() {
            completed = true;
        }
    }

    private final PassengerPushHub hub = new PassengerPushHub();
    private final PassengerPush push = new PassengerPush("TRIP_STATUS", 1L, 30, "已接单", "司机已接单", 0);

    @Test
    void onlyThatPassengerReceives() {
        FakeEmitter a = new FakeEmitter();
        FakeEmitter b = new FakeEmitter();
        hub.register(1L, a);
        hub.register(2L, b);

        hub.send(1L, push);

        assertThat(a.sent).hasSize(1);
        assertThat(b.sent).as("别的乘客收不到").isEmpty();
    }

    @Test
    void allDevicesOfSamePassengerReceive() {
        FakeEmitter phone = new FakeEmitter();
        FakeEmitter laptop = new FakeEmitter();
        hub.register(1L, phone);
        hub.register(1L, laptop);

        hub.send(1L, push);

        assertThat(phone.sent).hasSize(1);
        assertThat(laptop.sent).hasSize(1);
    }

    @Test
    void oldestConnectionIsClosedBeyondLimit() {
        List<FakeEmitter> all = new ArrayList<>();
        for (int i = 0; i < PassengerPushHub.MAX_PER_PASSENGER + 1; i++) {
            FakeEmitter e = new FakeEmitter();
            all.add(e);
            hub.register(1L, e);
        }
        assertThat(all.get(0).completed).as("最早的连接被关掉").isTrue();
        assertThat(hub.connectionCount()).isEqualTo(PassengerPushHub.MAX_PER_PASSENGER);
    }

    @Test
    void brokenConnectionIsRemovedWithoutAffectingOthers() {
        FakeEmitter broken = new FakeEmitter();
        broken.fail = true;
        FakeEmitter ok = new FakeEmitter();
        hub.register(1L, broken);
        hub.register(1L, ok);

        hub.send(1L, push);

        assertThat(ok.sent).as("断开的连接不影响另一台设备").hasSize(1);
        assertThat(hub.connectionCount()).isEqualTo(1);
    }

    @Test
    void offlinePassengerIsSimplySkipped() {
        hub.send(99L, push);   // 不报错就行
        assertThat(hub.connectionCount()).isZero();
    }
}