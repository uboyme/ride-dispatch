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
import com.caojie.ridedispatch.assistant.session.Session;
import com.caojie.ridedispatch.assistant.trace.TraceRecorder;
import com.caojie.ridedispatch.assistant.trip.TripQuery;
import com.caojie.ridedispatch.config.RideDispatchProperties;
import com.caojie.ridedispatch.service.OrderService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// 验证代码兜底：模型把"我这里""公司"当成地名时，代码不能拿它去高德搜。
// 不能用真模型测：v4 提示词下模型基本答对了，兜底根本不会被执行到，测了也白测。
// 所以用 Mock 让"模型"固定答错，专门看兜底这一层。不连数据库、Redis、模型，毫秒级跑完
@ExtendWith(MockitoExtension.class)
class AssistantServiceSelfLocationTest {

    private static final long PASSENGER = 1L;

    @Mock private IntentExtractor extractor;
    @Mock private PlaceResolver placeResolver;
    @Mock private FareEstimator fareEstimator;
    @Mock private NearbyDrivers nearbyDrivers;
    @Mock private AssistantStore store;
    @Mock private OrderService orderService;
    @Mock private RideDispatchProperties properties;
    @Mock private TraceRecorder traceRecorder;
    @Mock private TripQuery tripQuery;
    @Mock private RuleBook ruleBook;
    @Mock private ReActAgent reActAgent;

    @Test
    void selfLocationIsNeverSearched() {
        when(store.loadSession(PASSENGER)).thenReturn(Session.empty());
        // 假装模型犯了 v3 时的错：把"我这里"填进了起点
        RideIntent wrong = new RideIntent(List.of(Intent.CALL_RIDE), "我这里", "国贸", false, null, null);
        when(extractor.extract(anyString(), any()))
                .thenReturn(new IntentExtractor.Extraction(wrong, "mock", "", 0, null, null));
        when(placeResolver.resolve("国贸"))
                .thenReturn(new Resolution.Resolved(new Place("国贸", "朝阳区", 116.46, 39.91)));

        AssistantService service = new AssistantService(extractor, placeResolver, fareEstimator,
                nearbyDrivers, store, orderService, properties, traceRecorder, tripQuery, ruleBook, reActAgent);
        AssistantReply reply = service.chat(PASSENGER, "从我这里去国贸", null);

        verify(placeResolver, never()).resolve("我这里");   // 关键：没拿"我这里"去搜
        assertThat(reply.text()).isEqualTo("从哪里出发？");  // 终点照常定下，转去问起点
    }

    @Test
    void personalPlaceIsNeverSearched() {
        // 起点已经定了：兜底生效的话，下一句就该问终点
        when(store.loadSession(PASSENGER))
                .thenReturn(Session.empty().withFrom(new Place("国贸", "朝阳区", 116.46, 39.91)));
        RideIntent wrong = new RideIntent(List.of(Intent.CALL_RIDE), null, "公司", false, null, null);
        when(extractor.extract(anyString(), any()))
                .thenReturn(new IntentExtractor.Extraction(wrong, "mock", "", 0, null, null));

        AssistantService service = new AssistantService(extractor, placeResolver, fareEstimator,
                nearbyDrivers, store, orderService, properties, traceRecorder, tripQuery, ruleBook, reActAgent);
        AssistantReply reply = service.chat(PASSENGER, "去公司", null);

        verify(placeResolver, never()).resolve(anyString());   // 关键：什么都没拿去搜
        assertThat(reply.text()).contains("公司", "我不知道具体在哪");   // 说清楚为什么还要再问一遍
    }
}
