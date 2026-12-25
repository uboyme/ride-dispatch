package com.caojie.ridedispatch.assistant;

import com.caojie.ridedispatch.assistant.amap.Place;
import com.caojie.ridedispatch.assistant.fare.FareEstimator;
import com.caojie.ridedispatch.assistant.fare.NearbyDrivers;
import com.caojie.ridedispatch.assistant.intent.Intent;
import com.caojie.ridedispatch.assistant.intent.IntentExtractor;
import com.caojie.ridedispatch.assistant.intent.RideIntent;
import com.caojie.ridedispatch.assistant.place.PlaceResolver;
import com.caojie.ridedispatch.assistant.rule.RuleBook;
import com.caojie.ridedispatch.assistant.session.AssistantStore;
import com.caojie.ridedispatch.assistant.session.Session;
import com.caojie.ridedispatch.assistant.trace.TraceRecorder;
import com.caojie.ridedispatch.assistant.trip.CancelQuote;
import com.caojie.ridedispatch.assistant.trip.TripProgress;
import com.caojie.ridedispatch.assistant.trip.TripQuery;
import com.caojie.ridedispatch.config.RideDispatchProperties;
import com.caojie.ridedispatch.enums.OrderStatus;
import com.caojie.ridedispatch.service.OrderService;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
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
    private final RuleBook ruleBook = mock(RuleBook.class);
    private final AssistantService service = new AssistantService(extractor, mock(PlaceResolver.class),
            mock(FareEstimator.class), mock(NearbyDrivers.class), store, orderService,
            mock(RideDispatchProperties.class), mock(TraceRecorder.class), tripQuery, ruleBook);

    private AssistantReply say(Intent intent, String text, Session session) {
        return say(new RideIntent(List.of(intent), null, null, false, null, null), text, session);
    }

    private AssistantReply say(RideIntent intent, String text, Session session) {
        when(store.loadSession(PASSENGER)).thenReturn(session);
        when(extractor.extract(anyString(), any())).thenReturn(new IntentExtractor.Extraction(
                intent, "mock", "", 0, null, null));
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

    // ---------- 一句话多个意图 ----------

    private static final CancelQuote FREE = new CancelQuote(
            100L, OrderStatus.ACCEPTED, true, BigDecimal.ZERO, "国贸", "望京");

    private static RideIntent multi(String to, String ruleQuestion, Intent... intents) {
        return new RideIntent(List.of(intents), null, to, false, null, ruleQuestion);
    }

    @Test
    void twoQuestionsAreAnsweredInOrder() {
        when(tripQuery.progress(PASSENGER)).thenReturn(Optional.of(new TripProgress(
                100L, OrderStatus.EN_ROUTE_TO_PICKUP, "前往上车点", "张师傅", 800, 2)));
        when(tripQuery.cancelQuote(PASSENGER)).thenReturn(Optional.of(FREE));

        AssistantReply reply = say(multi(null, null, Intent.ASK_PROGRESS, Intent.ASK_CANCEL_FEE),
                "司机怎么还没到？取消要钱吗", Session.empty());

        assertThat(reply.text().split("\n")).hasSize(2);
        assertThat(reply.text()).containsSubsequence("800 米", "现在取消不收费");
        assertThat(reply.progress()).isNotNull();
        assertThat(reply.cancel()).isNull();   // 只是打听，不出取消卡
    }

    @Test
    void askingCancelFeeWithoutOrderGetsTheRule() {
        when(tripQuery.cancelQuote(PASSENGER)).thenReturn(Optional.empty());
        when(ruleBook.search(anyString())).thenReturn(List.of("取消规则原文"));

        assertThat(say(Intent.ASK_CANCEL_FEE, "取消要钱吗", Session.empty()).text()).isEqualTo("取消规则原文");
    }

    @Test
    void cancelCardAlreadyShowsTheFeeSoItIsNotRepeated() {
        when(tripQuery.cancelQuote(PASSENGER)).thenReturn(Optional.of(FREE));

        AssistantReply reply = say(multi(null, null, Intent.CANCEL, Intent.ASK_CANCEL_FEE),
                "帮我取消吧，要扣钱吗", Session.empty());

        assertThat(reply.cancel()).isNotNull();
        assertThat(reply.text()).containsOnlyOnce("现在取消不收费");
    }

    @Test
    void ruleQuestionIsAnsweredBeforeTheRideGoesOn() {
        when(ruleBook.search("起步价多少")).thenReturn(List.of("计价规则原文"));

        AssistantReply reply = say(multi(null, "起步价多少", Intent.CALL_RIDE, Intent.ASK_RULE),
                "我要叫车，起步价多少", Session.empty());

        assertThat(reply.text()).isEqualTo("计价规则原文\n从哪里出发？");
    }

    @Test
    void unknownRuleIsAdmittedInsteadOfGuessed() {
        assertThat(say(multi(null, "能带狗吗", Intent.ASK_RULE), "能带狗吗", Session.empty()).text())
                .contains("没有查到");
    }

    @Test
    void cancelPlusNewRideWithOrderCancelsFirst() {
        when(tripQuery.cancelQuote(PASSENGER)).thenReturn(Optional.of(FREE));

        AssistantReply reply = say(multi("望京", null, Intent.CANCEL, Intent.CALL_RIDE),
                "取消吧，重新叫一辆去望京", Session.empty());

        assertThat(reply.cancel()).isNotNull();
        assertThat(reply.text()).endsWith("取消后再告诉我新的行程。");
    }

    @Test
    void cancelPlusNewRideWithoutOrderKeepsTheConversation() {
        // "不去了，改去……"被模型听成"取消 + 叫车"：没有订单可取消，不能把已经定好的起点清掉
        when(tripQuery.cancelQuote(PASSENGER)).thenReturn(Optional.empty());
        Session s = Session.empty().withFrom(new Place("国贸", "朝阳区", 116.46, 39.91));

        AssistantReply reply = say(multi(null, null, Intent.CANCEL, Intent.CALL_RIDE), "不去那了，换个地方", s);

        assertThat(reply.text()).isEqualTo("要去哪里？");
    }
}
