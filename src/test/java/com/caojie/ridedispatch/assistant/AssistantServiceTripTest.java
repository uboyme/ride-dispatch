package com.caojie.ridedispatch.assistant;

import com.caojie.ridedispatch.assistant.amap.Place;
import com.caojie.ridedispatch.assistant.fare.FareEstimator;
import com.caojie.ridedispatch.assistant.fare.NearbyDrivers;
import com.caojie.ridedispatch.assistant.intent.Intent;
import com.caojie.ridedispatch.assistant.intent.IntentExtractor;
import com.caojie.ridedispatch.assistant.intent.RideIntent;
import com.caojie.ridedispatch.assistant.place.PlaceResolver;
import com.caojie.ridedispatch.assistant.session.AssistantStore;
import com.caojie.ridedispatch.assistant.session.Session;
import com.caojie.ridedispatch.assistant.trace.TraceRecorder;
import com.caojie.ridedispatch.assistant.trip.CancelQuote;
import com.caojie.ridedispatch.assistant.trip.TripQuery;
import com.caojie.ridedispatch.config.RideDispatchProperties;
import com.caojie.ridedispatch.enums.OrderStatus;
import com.caojie.ridedispatch.service.OrderService;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AssistantServiceTripTest {

    private static final long PASSENGER = 1L;

    private final IntentExtractor extractor = mock(IntentExtractor.class);
    private final AssistantStore store = mock(AssistantStore.class);
    private final OrderService orderService = mock(OrderService.class);
    private final TripQuery tripQuery = mock(TripQuery.class);
    private final AssistantService service = new AssistantService(extractor, mock(PlaceResolver.class),
            mock(FareEstimator.class), mock(NearbyDrivers.class), store, orderService,
            mock(RideDispatchProperties.class), mock(TraceRecorder.class), tripQuery);

    private AssistantReply say(Intent intent, String text, Session session) {
        when(store.loadSession(PASSENGER)).thenReturn(session);
        when(extractor.extract(anyString(), any())).thenReturn(new IntentExtractor.Extraction(
                new RideIntent(intent, null, null, false, null), "mock", "", 0, null, null));
        return service.chat(PASSENGER, text, null);
    }

    @Test
    void cancelOnlyShowsCardForOwnOrder() {
        when(tripQuery.cancelQuote(PASSENGER)).thenReturn(Optional.of(new CancelQuote(
                100L, OrderStatus.ACCEPTED, true, BigDecimal.ZERO, "国贸", "望京")));

        // 说的是别人的订单号，出的仍然是自己那一单的取消卡
        AssistantReply reply = say(Intent.CANCEL, "帮我取消订单 2000003", Session.empty());

        assertThat(reply.cancel().orderId()).isEqualTo(100L);
        verifyNoInteractions(orderService);   // 对话里不会真的取消
    }

    @Test
    void cancelWithoutOrderClearsSessionAndOldCard() {
        when(tripQuery.cancelQuote(PASSENGER)).thenReturn(Optional.empty());
        Session withCard = Session.empty()
                .withFrom(new Place("国贸", "朝阳区", 116.46, 39.91))
                .withTo(new Place("望京", "朝阳区", 116.48, 39.99))
                .withCard("old-card");

        AssistantReply reply = say(Intent.CANCEL, "算了，不打了", withCard);

        assertThat(reply.text()).startsWith("好的，先不叫了");
        verify(store).saveSession(eq(PASSENGER), argThat(s -> s.cardId() == null && s.from() == null));
    }

    @Test
    void progressWithoutOrder() {
        when(tripQuery.progress(PASSENGER)).thenReturn(Optional.empty());
        assertThat(say(Intent.ASK_PROGRESS, "司机到哪了", Session.empty()).text()).contains("没有进行中的订单");
    }
}
