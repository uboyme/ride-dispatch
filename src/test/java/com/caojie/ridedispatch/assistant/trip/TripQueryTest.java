package com.caojie.ridedispatch.assistant.trip;

import com.caojie.ridedispatch.assistant.fare.FareProperties;
import com.caojie.ridedispatch.config.RideDispatchProperties;
import com.caojie.ridedispatch.entity.Driver;
import com.caojie.ridedispatch.entity.RideOrder;
import com.caojie.ridedispatch.enums.OrderStatus;
import com.caojie.ridedispatch.mapper.DriverMapper;
import com.caojie.ridedispatch.service.DriverService;
import com.caojie.ridedispatch.service.OrderService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@SuppressWarnings("unchecked")
class TripQueryTest {

    private static final long PASSENGER = 1L;

    private final OrderService orderService = mock(OrderService.class);
    private final DriverMapper driverMapper = mock(DriverMapper.class);
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final HashOperations<String, Object, Object> hash = mock(HashOperations.class);
    private final ZSetOperations<String, String> zset = mock(ZSetOperations.class);
    private final FareProperties fare = new FareProperties(
            new BigDecimal("13"), 3, new BigDecimal("2.3"), 1.3, new BigDecimal("1.5"));
    private final TripQuery query = new TripQuery(orderService, driverMapper, redis, fare);
    private final RideOrder order = new RideOrder();

    @BeforeEach
    void setUp() {
        order.setId(100L);
        order.setDriverId(9L);
        order.setStartLng(new BigDecimal("116.397"));
        order.setStartLat(new BigDecimal("39.908"));
        order.setEndLng(new BigDecimal("116.397"));
        order.setEndLat(new BigDecimal("39.998"));
        Driver d = new Driver();
        d.setName("张三");
        d.setCarPlate("京A12345");
        when(orderService.currentOrderOfPassenger(PASSENGER)).thenReturn(order);
        when(driverMapper.selectById(9L)).thenReturn(d);
        doReturn(hash).when(redis).opsForHash();
        doReturn(zset).when(redis).opsForZSet();
        // 司机在起点正北约 1 公里
        when(hash.get(DriverService.POSITION_KEY, "9")).thenReturn("116.397,39.917");
        reportedSecondsAgo(3);
    }

    private static RideDispatchProperties props() {
        RideDispatchProperties p = mock(RideDispatchProperties.class);
        when(p.freeCancellationMinutes()).thenReturn(3L);
        return p;
    }

    private void reportedSecondsAgo(int s) {
        when(zset.score(DriverService.HEARTBEAT_KEY, "9"))
                .thenReturn((double) (System.currentTimeMillis() - s * 1000L));
    }

    @Test
    void enRouteShowsDistanceToPickup() {
        order.setStatus(OrderStatus.EN_ROUTE_TO_PICKUP);
        TripProgress p = query.progress(PASSENGER).orElseThrow();
        assertThat(p.distanceMeters()).isBetween(1250, 1350);   // 1 公里 × 1.3
        assertThat(p.etaMinutes()).isEqualTo(4);
        assertThat(TripReplies.progress(p)).contains("张师傅", "京A12345", "1.3 公里");
    }

    @Test
    void onTripMeasuresToDestination() {
        order.setStatus(OrderStatus.IN_PROGRESS);
        assertThat(query.progress(PASSENGER).orElseThrow().distanceMeters()).isGreaterThan(10_000);
    }

    @Test
    void stalePositionGivesNoDistance() {
        order.setStatus(OrderStatus.EN_ROUTE_TO_PICKUP);
        reportedSecondsAgo(60);
        TripProgress p = query.progress(PASSENGER).orElseThrow();
        assertThat(p.distanceMeters()).isNull();
        assertThat(TripReplies.progress(p)).contains("位置暂时没有更新");
    }

    @Test
    void dispatchedButNotAcceptedHidesDriver() {
        order.setStatus(OrderStatus.DISPATCHED);
        assertThat(query.progress(PASSENGER).orElseThrow().driver()).isNull();
    }

    @Test
    void quoteOnlyReadsNeverCancels() {
        order.setStatus(OrderStatus.ARRIVED);
        when(orderService.quoteCancelFee(order)).thenReturn(new BigDecimal("5.00"));
        CancelQuote q = query.cancelQuote(PASSENGER).orElseThrow();
        assertThat(TripReplies.cancel(q, props())).contains("到上车点", "收 5 元");
        verify(orderService, never()).cancel(any(), any(), any());
    }

    @Test
    void cannotCancelOnceTripStarted() {
        order.setStatus(OrderStatus.IN_PROGRESS);
        assertThat(query.cancelQuote(PASSENGER).orElseThrow().allowed()).isFalse();
    }

    // ---------- 地图上的那辆车 ----------

    private TripTrack track(OrderStatus status) {
        order.setStatus(status);
        return query.track(PASSENGER).orElseThrow();
    }

    @Test
    void trackShowsWhereTheCarIs() {
        TripTrack t = track(OrderStatus.EN_ROUTE_TO_PICKUP);
        assertThat(t.lng()).isEqualTo(116.397);
        assertThat(t.lat()).isEqualTo(39.917);
        assertThat(t.distanceMeters()).isBetween(1250, 1350);   // 和对话里"查进度"说的是同一个数
        assertThat(t.etaMinutes()).isEqualTo(4);
    }

    @ParameterizedTest
    @EnumSource(value = OrderStatus.class, names = {"PENDING_DISPATCH", "DISPATCHED"})
    void driverWhoHasNotAcceptedIsNotTracked(OrderStatus status) {
        assertThat(track(status).lng()).isNull();
        verifyNoInteractions(redis);   // 连查都不查
    }

    @Test
    void lostSignalShowsNoPositionInsteadOfAWrongOne() {
        reportedSecondsAgo(60);
        TripTrack t = track(OrderStatus.IN_PROGRESS);
        assertThat(t.lng()).isNull();
        assertThat(t.distanceMeters()).isNull();
        assertThat(t.status()).isEqualTo(OrderStatus.IN_PROGRESS);   // 行程状态照样给，页面不会以为行程没了
    }

    @Test
    void arrivedCarIsShownWithoutDistance() {
        TripTrack t = track(OrderStatus.ARRIVED);
        assertThat(t.lng()).isNotNull();
        assertThat(t.distanceMeters()).isNull();
    }

    @Test
    void nothingToTrackOnceTheTripIsOver() {
        when(orderService.currentOrderOfPassenger(PASSENGER)).thenReturn(null);
        assertThat(query.track(PASSENGER)).isEmpty();
    }

    // ---------- 刷新页面后恢复这一单 ----------

    @Test
    void currentTripCarriesTheCarSoRefreshDoesNotLoseIt() {
        order.setStatus(OrderStatus.EN_ROUTE_TO_PICKUP);
        when(orderService.quoteCancelFee(order)).thenReturn(BigDecimal.ZERO);
        CurrentTrip t = query.current(PASSENGER).orElseThrow();
        assertThat(t.carPlate()).isEqualTo("京A12345");
        assertThat(t.driverName()).isEqualTo("张师傅");   // 只有姓，不给全名
        assertThat(t.canCancel()).isTrue();
        assertThat(t.cancelFee()).isZero();
    }

    @Test
    void currentTripHidesTheDriverBeforeAccepting() {
        order.setStatus(OrderStatus.DISPATCHED);
        assertThat(query.current(PASSENGER).orElseThrow().carPlate()).isNull();
        verifyNoInteractions(driverMapper);
    }

    @Test
    void currentTripCannotBeCancelledOnTheRoad() {
        order.setStatus(OrderStatus.IN_PROGRESS);
        CurrentTrip t = query.current(PASSENGER).orElseThrow();
        assertThat(t.canCancel()).isFalse();
        assertThat(t.cancelFee()).isNull();
    }
}
