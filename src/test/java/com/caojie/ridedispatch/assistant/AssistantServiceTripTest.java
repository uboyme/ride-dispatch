package com.caojie.ridedispatch.assistant;

import com.caojie.ridedispatch.assistant.agent.ReActAgent;
import com.caojie.ridedispatch.assistant.amap.Place;
import com.caojie.ridedispatch.assistant.fare.FareEstimator;
import com.caojie.ridedispatch.assistant.fare.NearbyDrivers;
import com.caojie.ridedispatch.assistant.intent.Intent;
import com.caojie.ridedispatch.assistant.intent.IntentExtractor;
import com.caojie.ridedispatch.assistant.intent.RideIntent;
import com.caojie.ridedispatch.assistant.place.PlaceResolver;
import com.caojie.ridedispatch.assistant.rule.RuleBook;
import com.caojie.ridedispatch.assistant.rule.RulePassage;
import com.caojie.ridedispatch.assistant.session.AssistantStore;
import com.caojie.ridedispatch.assistant.session.Session;
import com.caojie.ridedispatch.assistant.trace.TraceOutcome;
import com.caojie.ridedispatch.assistant.trace.TraceRecorder;
import com.caojie.ridedispatch.assistant.trace.TurnTrace;
import com.caojie.ridedispatch.assistant.trip.CancelQuote;
import com.caojie.ridedispatch.assistant.trip.TripProgress;
import com.caojie.ridedispatch.assistant.trip.TripQuery;
import com.caojie.ridedispatch.common.BizException;
import com.caojie.ridedispatch.common.ErrorCode;
import com.caojie.ridedispatch.config.RideDispatchProperties;
import com.caojie.ridedispatch.enums.OrderStatus;
import com.caojie.ridedispatch.service.OrderService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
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
    // 默认没答出来：这个类里原有的用例测的都是固定流程的答案
    private final ReActAgent reActAgent = mock(ReActAgent.class);
    private final TraceRecorder traceRecorder = mock(TraceRecorder.class);
    private final RideDispatchProperties properties = mock(RideDispatchProperties.class);
    private final AssistantService service = new AssistantService(extractor, mock(PlaceResolver.class),
            mock(FareEstimator.class), mock(NearbyDrivers.class), store, orderService,
            properties, traceRecorder, tripQuery, ruleBook, reActAgent);

    @BeforeEach
    void agentGivesUpByDefault() {
        agentAnswers("降级的话", true);
        when(properties.freeCancellationMinutes()).thenReturn(3L);
        when(properties.cancellationFee()).thenReturn(new BigDecimal("5.00"));
    }

    private void agentAnswers(String text, boolean degraded, String... steps) {
        when(reActAgent.answer(anyLong(), anyString(), any(), anyLong()))
                .thenReturn(new ReActAgent.Answer(text, degraded, 0, List.of(steps), 2, 100, 10, 5, List.of()));
    }

    private static RulePassage rule(String title, String text) {
        return new RulePassage(title, text, "平台规则");
    }

    private TraceOutcome outcome() {
        ArgumentCaptor<TurnTrace> trace = ArgumentCaptor.forClass(TurnTrace.class);
        verify(traceRecorder).record(trace.capture());
        return trace.getValue().getOutcome();
    }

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
        when(ruleBook.search(anyString())).thenReturn(List.of(rule("取消订单", "取消规则原文")));

        assertThat(say(Intent.ASK_CANCEL_FEE, "取消要钱吗", Session.empty()).text()).isEqualTo("取消规则原文");
    }

    @Test
    void cancelCardAlreadyShowsTheFeeSoItIsNotRepeated() {
        when(tripQuery.cancelQuote(PASSENGER)).thenReturn(Optional.of(FREE));

        AssistantReply reply = say(multi(null, null, Intent.CANCEL, Intent.ASK_CANCEL_FEE),
                "帮我取消吧，要扣钱吗", Session.empty());

        assertThat(reply.cancel()).isNotNull();
        assertThat(reply.text()).isEqualTo("现在取消不收费。确定要取消吗？");   // 卡上不说以后的价：他马上就要点了
    }

    @Test
    void ruleQuestionIsAnsweredBeforeTheRideGoesOn() {
        when(ruleBook.search("起步价多少")).thenReturn(List.of(rule("快车计价", "计价规则原文"), rule("预估价", "别的")));

        AssistantReply reply = say(multi(null, "起步价多少", Intent.CALL_RIDE, Intent.ASK_RULE),
                "我要叫车，起步价多少", Session.empty());

        assertThat(reply.text()).isEqualTo("计价规则原文\n从哪里出发？");   // 只给最相关的一条
        assertThat(reply.sources()).extracting(RulePassage::title).containsExactly("快车计价");
    }

    @Test
    void sourcesFromTheAgentReachThePassenger() {
        when(reActAgent.answer(anyLong(), anyString(), any(), anyLong())).thenReturn(new ReActAgent.Answer(
                "可以带猫。", false, 0, List.of(), 2, 100, 10, 5, List.of(rule("行李和宠物", "原文"))));

        AssistantReply reply = say(multi(null, "能带猫吗", Intent.ASK_RULE), "能带猫吗", Session.empty());

        assertThat(reply.sources()).extracting(RulePassage::title).containsExactly("行李和宠物");
        verify(reActAgent).answer(anyLong(), anyString(), eq("能带猫吗"), anyLong());   // 问规则的那部分要传过去
        verifyNoInteractions(ruleBook);   // ReAct 答出来了，固定流程就不用再查一遍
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

    // ---------- 混合方案：提问走 ReAct，办事走固定流程 ----------

    @Test
    void questionsAreAnsweredByTheAgent() {
        when(tripQuery.cancelQuote(PASSENGER)).thenReturn(Optional.of(FREE));
        agentAnswers("司机到楼下以后取消要收5元。", false, "get_cancel_fee{} → 现在取消不收费。");
        Session s = Session.empty().withFrom(new Place("国贸", "朝阳区", 116.46, 39.91));

        AssistantReply reply = say(Intent.ASK_CANCEL_FEE, "司机到楼下以后我再取消，要花钱吗", s);

        assertThat(reply.text()).isEqualTo("司机到楼下以后取消要收5元。");   // 固定流程会答成"现在取消不收费"
        assertThat(outcome()).isEqualTo(TraceOutcome.ANSWERED);
        verify(store).saveSession(PASSENGER, s);   // 只是问一句，叫车进展不变
    }

    @Test
    void agentGivingUpFallsBackToTheFixedAnswer() {
        when(tripQuery.cancelQuote(PASSENGER)).thenReturn(Optional.of(FREE));

        assertThat(say(Intent.ASK_CANCEL_FEE, "取消要钱吗", Session.empty()).text())
                .contains("现在取消不收费", "收 5 元");   // 只说现在免费不够，还要说什么时候开始收
        assertThat(outcome()).isEqualTo(TraceOutcome.FALLBACK);
    }

    @Test
    void agentErrorNeverReachesThePassenger() {
        when(tripQuery.cancelQuote(PASSENGER)).thenReturn(Optional.of(FREE));
        when(reActAgent.answer(anyLong(), anyString(), any(), anyLong()))
                .thenThrow(new BizException(ErrorCode.LLM_CIRCUIT_OPEN));

        assertThat(say(Intent.ASK_CANCEL_FEE, "取消要钱吗", Session.empty()).text()).startsWith("现在取消不收费。");
    }

    @Test
    void progressDataIsAttachedOnlyWhenTheAgentLookedItUp() {
        when(tripQuery.progress(PASSENGER)).thenReturn(Optional.of(new TripProgress(
                100L, OrderStatus.EN_ROUTE_TO_PICKUP, "前往上车点", "张师傅", 800, 2)));

        agentAnswers("还有800米。", false, "get_trip_progress{} → ……");
        assertThat(say(Intent.ASK_PROGRESS, "司机到哪了", Session.empty()).progress()).isNotNull();

        // 问的是别人的单，它没去查：不能把乘客自己的进度卡贴上去
        agentAnswers("我只能查你自己的订单。", false);
        assertThat(say(Intent.ASK_PROGRESS, "我朋友的车到哪了", Session.empty()).progress()).isNull();
    }

    @Test
    void actionsNeverGoToTheAgent() {
        when(tripQuery.cancelQuote(PASSENGER)).thenReturn(Optional.of(FREE));

        say(multi(null, null, Intent.CANCEL, Intent.ASK_CANCEL_FEE), "帮我取消吧，要扣钱吗", Session.empty());
        say(multi(null, "起步价多少", Intent.ASK_RULE, Intent.CALL_RIDE), "我要叫车，起步价多少", Session.empty());
        say(Intent.OTHER, "今天天气怎么样", Session.empty());

        verifyNoInteractions(reActAgent);
    }

    @Test
    void unrelatedWordsWithAnOrderAreStillLookedInto() {
        // 真实发生过："车是什么颜色的，我下楼找找"被判成和叫车无关，一句话打发了
        when(tripQuery.progress(PASSENGER)).thenReturn(Optional.of(new TripProgress(
                100L, OrderStatus.ARRIVED, "司机已到达", "白色大众朗逸 京A12345", null, null)));

        assertThat(say(Intent.OTHER, "车是什么颜色的，我下楼找找", Session.empty()).text())
                .contains("白色大众朗逸");   // ReAct 没答出来，也把这一单的情况告诉他

        agentAnswers("是白色的大众朗逸。", false, "get_trip_progress{} → ……");
        assertThat(say(Intent.OTHER, "车是什么颜色的，我下楼找找", Session.empty()).text()).isEqualTo("是白色的大众朗逸。");
    }
}
