package com.caojie.ridedispatch.assistant;

import com.caojie.ridedispatch.assistant.agent.ReActAgent;
import com.caojie.ridedispatch.assistant.amap.Place;
import com.caojie.ridedispatch.assistant.fare.FareEstimator;
import com.caojie.ridedispatch.assistant.fare.NearbyDrivers;
import com.caojie.ridedispatch.assistant.intent.Intent;
import com.caojie.ridedispatch.assistant.intent.IntentExtractor;
import com.caojie.ridedispatch.assistant.intent.RideIntent;
import com.caojie.ridedispatch.assistant.place.PlaceResolver;
import com.caojie.ridedispatch.assistant.place.Resolution;
import com.caojie.ridedispatch.assistant.rule.RuleBook;
import com.caojie.ridedispatch.assistant.session.AssistantStore;
import com.caojie.ridedispatch.assistant.session.ConfirmCard;
import com.caojie.ridedispatch.assistant.session.Session;
import com.caojie.ridedispatch.assistant.session.Slot;
import com.caojie.ridedispatch.assistant.trace.TraceRecorder;
import com.caojie.ridedispatch.assistant.trip.TripQuery;
import com.caojie.ridedispatch.config.RideDispatchProperties;
import com.caojie.ridedispatch.service.OrderService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

// 叫车叫到一半（正在选候选、刚问了问题、卡已经出了），乘客说了句对不上的话：
// 接着他进行到的那一步说，不能让他觉得前面白说了
class AssistantServiceMidwayTest {

    private static final long PASSENGER = 1L;
    private static final Place GUOMAO = new Place("国贸", "朝阳区", 116.46, 39.91);
    private static final Place WANGJING = new Place("望京SOHO", "朝阳区", 116.48, 39.99);
    private static final Place WANDA_A = new Place("万达广场(石景山店)", "石景山区", 116.22, 39.90);
    private static final Place WANDA_B = new Place("万达广场(通州店)", "通州区", 116.64, 39.90);

    private final IntentExtractor extractor = mock(IntentExtractor.class);
    private final PlaceResolver places = mock(PlaceResolver.class);
    private final FareEstimator fares = mock(FareEstimator.class);
    private final NearbyDrivers drivers = mock(NearbyDrivers.class);
    private final AssistantStore store = mock(AssistantStore.class);
    private final OrderService orders = mock(OrderService.class);
    private final ReActAgent agent = mock(ReActAgent.class);
    private final RideDispatchProperties props = new RideDispatchProperties(
            new BigDecimal("5.00"), 3, 3.0, 10, "driver:geo:", 15, 5, 30, 300, 24, 30, null);
    // TripQuery 是 mock，默认没有进行中的订单
    private final AssistantService service = new AssistantService(extractor, places, fares, drivers, store,
            orders, props, mock(TraceRecorder.class), mock(TripQuery.class), mock(RuleBook.class), agent);

    @BeforeEach
    void setUp() {
        when(fares.estimate(any(), any(), any())).thenReturn(new FareEstimator.Estimate(13.8, new BigDecimal("38")));
        when(drivers.around(any(), any())).thenReturn(new NearbyDrivers.Supply(4, 600));
    }

    private static Session cardShown() {
        return Session.empty().withFrom(GUOMAO).withTo(WANGJING).withCard("old-card");
    }

    private AssistantReply say(Session session, String text, Intent intent, String from, String to) {
        when(store.loadSession(PASSENGER)).thenReturn(session);
        when(extractor.extract(anyString(), any())).thenReturn(new IntentExtractor.Extraction(
                new RideIntent(List.of(intent), from, to, false, null, null), "mock", "", 0, null, null));
        return service.chat(PASSENGER, text, null);
    }

    private Session saved() {
        ArgumentCaptor<Session> s = ArgumentCaptor.forClass(Session.class);
        verify(store).saveSession(anyLong(), s.capture());
        return s.getValue();
    }

    // ---------- 卡已经出了 ----------

    // 说"确认"听成叫车、问"现在有车了吗"听成问进度、说"奥莱那个"听成无关：都再出一张新算的卡
    @ParameterizedTest
    @EnumSource(value = Intent.class, names = {"CALL_RIDE", "ASK_PROGRESS", "OTHER"})
    void unchangedTripGetsAFreshCard(Intent intent) {
        AssistantReply reply = say(cardShown(), "随便一句", intent, null, null);

        assertThat(reply.text()).contains("行程没变", "点“确认叫车”", "4 位空闲司机");
        assertThat(saved().cardId()).isEqualTo(reply.card().id()).isNotEqualTo("old-card");   // 旧卡作废
        verifyNoInteractions(orders, places, agent);   // 打字不下单，也不用再搜地点
    }

    @Test
    void placesCopiedBackByTheModelAreNotSearchedAgain() {
        // 评测 card-01：乘客只说了"确认，就这趟"，模型把两个地点原样抄了回来
        AssistantReply reply = say(cardShown(), "确认，就这趟", Intent.CALL_RIDE, "国贸", "望京SOHO（朝阳区）");

        assertThat(reply.card()).isNotNull();
        verifyNoInteractions(places);
    }

    @Test
    void changingTheDestinationIsANormalNewCard() {
        when(places.resolve("西单")).thenReturn(new Resolution.Resolved(new Place("西单", "西城区", 116.37, 39.91)));

        AssistantReply reply = say(cardShown(), "改成去西单", Intent.CALL_RIDE, null, "西单");

        assertThat(reply.card().to().name()).isEqualTo("西单");
        assertThat(reply.text()).isEqualTo("确认一下行程：");
    }

    @Test
    void newDestinationReplacesTheOldOneEvenIfTheStartNeedsChoosing() {
        // 已经要去望京，又说"从万达广场去国贸"：选完是哪个万达，终点要换成国贸，不能还是望京
        Session s = cardShown().askChoice(Slot.FROM, List.of(WANDA_A, WANDA_B)).rememberTo("国贸");
        when(store.loadSession(PASSENGER)).thenReturn(s);
        when(places.resolve("国贸")).thenReturn(new Resolution.Resolved(GUOMAO));

        ConfirmCard card = service.chat(PASSENGER, null, 1).card();

        assertThat(card.from()).isEqualTo(WANDA_B);
        assertThat(card.to()).isEqualTo(GUOMAO);
    }

    // ---------- 正在选候选 ----------

    @ParameterizedTest
    @EnumSource(value = Intent.class, names = {"CALL_RIDE", "OTHER"})
    void unmatchedChoiceShowsTheListAgain(Intent intent) {
        Session s = Session.empty().askChoice(Slot.FROM, List.of(WANDA_A, WANDA_B));

        AssistantReply reply = say(s, "第五个", intent, null, null);

        assertThat(reply.choices()).containsExactly(WANDA_A, WANDA_B);
        assertThat(saved().choosingFor()).isEqualTo(Slot.FROM);   // 还在选，没有丢
    }

    // ---------- 刚问了问题 ----------

    @Test
    void offTopicRepeatsTheQuestion() {
        Session s = Session.empty().withFrom(GUOMAO).asking(Slot.TO);
        assertThat(say(s, "今天天气怎么样", Intent.OTHER, null, null).text()).endsWith("要去哪里？");
    }

    // ---------- 家、公司 ----------

    @Test
    void homeAsDestinationExplainsAndWaitsForTheDestination() {
        AssistantReply reply = say(Session.empty(), "回家", Intent.CALL_RIDE, null, "回家");

        assertThat(reply.text()).contains("回家", "不知道具体在哪");
        // 接着等终点。先问"从哪里出发"的话，他回答的家庭地址会被当成起点
        assertThat(saved().asking()).isEqualTo(Slot.TO);
        verifyNoInteractions(places);
    }

    @Test
    void officeAsStartKeepsTheDestination() {
        say(Session.empty(), "从公司去国贸", Intent.CALL_RIDE, "公司", "国贸");

        Session s = saved();
        assertThat(s.asking()).isEqualTo(Slot.FROM);
        assertThat(s.pendingTo()).isEqualTo("国贸");   // 不用再说一遍
    }
}
