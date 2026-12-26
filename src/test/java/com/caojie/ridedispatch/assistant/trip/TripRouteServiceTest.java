package com.caojie.ridedispatch.assistant.trip;

import com.caojie.ridedispatch.assistant.amap.AmapClient;
import com.caojie.ridedispatch.assistant.trip.TripQuery.Position;
import com.caojie.ridedispatch.assistant.trip.TripRoute.Leg;
import com.caojie.ridedispatch.common.BizException;
import com.caojie.ridedispatch.common.ErrorCode;
import com.caojie.ridedispatch.entity.RideOrder;
import com.caojie.ridedispatch.enums.OrderStatus;
import com.caojie.ridedispatch.service.OrderService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@SuppressWarnings("unchecked")
class TripRouteServiceTest {

    private static final long PASSENGER = 1L;
    private static final long DRIVER = 9L;

    private final OrderService orderService = mock(OrderService.class);
    private final TripQuery tripQuery = mock(TripQuery.class);
    private final AmapClient amap = mock(AmapClient.class);
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final Map<String, String> saved = new HashMap<>();   // 假的 Redis
    private final TripRouteService service = new TripRouteService(
            orderService, tripQuery, amap, redis, JsonMapper.builder().build());
    private final RideOrder order = new RideOrder();

    @BeforeEach
    void setUp() {
        order.setId(100L);
        order.setDriverId(DRIVER);
        order.setStartLng(new BigDecimal("116.40"));
        order.setStartLat(new BigDecimal("39.90"));
        order.setEndLng(new BigDecimal("116.45"));
        order.setEndLat(new BigDecimal("39.95"));
        when(orderService.currentOrderOfPassenger(PASSENGER)).thenReturn(order);
        when(orderService.currentOrderOfDriver(DRIVER)).thenReturn(order);
        when(tripQuery.freshPosition(DRIVER)).thenReturn(Optional.of(new Position(116.39, 39.89)));

        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        when(ops.get(anyString())).thenAnswer(i -> saved.get(i.<String>getArgument(0)));
        doAnswer(i -> saved.put(i.getArgument(0), i.getArgument(1)))
                .when(ops).set(anyString(), anyString(), any(Duration.class));
        when(amap.drivingRoute(anyDouble(), anyDouble(), anyDouble(), anyDouble()))
                .thenReturn(List.of(new double[]{116.41, 39.91}, new double[]{116.42, 39.92}));
    }

    private TripRoute route(OrderStatus status) {
        order.setStatus(status);
        return service.forPassenger(PASSENGER).orElseThrow();
    }

    @Test
    void comingToPickUpGoesFromTheCarToTheStart() {
        TripRoute r = route(OrderStatus.EN_ROUTE_TO_PICKUP);
        assertThat(r.leg()).isEqualTo(Leg.PICKUP);
        assertThat(r.planned()).isTrue();
        // 头尾是真正的位置，中间是高德给的马路
        assertThat(r.points()).hasSize(4);
        assertThat(r.points().getFirst()).containsExactly(116.39, 39.89);
        assertThat(r.points().getLast()).containsExactly(116.40, 39.90);
    }

    @ParameterizedTest
    @EnumSource(value = OrderStatus.class, names = {"PENDING_DISPATCH", "DISPATCHED", "ARRIVED", "IN_PROGRESS"})
    void otherwiseGoesFromStartToDestination(OrderStatus status) {
        TripRoute r = route(status);
        assertThat(r.leg()).isEqualTo(Leg.TRIP);
        assertThat(r.points().getFirst()).containsExactly(116.40, 39.90);
        assertThat(r.points().getLast()).containsExactly(116.45, 39.95);
        verifyNoInteractions(tripQuery);   // 这一段不需要知道司机在哪
    }

    @Test
    void eachLegAsksAmapOnlyOnce() {
        for (int i = 0; i < 5; i++) route(OrderStatus.EN_ROUTE_TO_PICKUP);
        for (int i = 0; i < 5; i++) route(OrderStatus.IN_PROGRESS);
        verify(amap, times(2)).drivingRoute(anyDouble(), anyDouble(), anyDouble(), anyDouble());
        // 从 Redis 读回来的和刚查到的一样
        assertThat(route(OrderStatus.IN_PROGRESS).points().getLast()).containsExactly(116.45, 39.95);
    }

    @Test
    void amapDownFallsBackToAStraightLineAndIsNotRemembered() {
        when(amap.drivingRoute(anyDouble(), anyDouble(), anyDouble(), anyDouble()))
                .thenThrow(new BizException(ErrorCode.MAP_SERVICE_UNAVAILABLE));
        TripRoute r = route(OrderStatus.IN_PROGRESS);
        assertThat(r.planned()).isFalse();
        assertThat(r.points()).hasSize(2);
        assertThat(saved).isEmpty();   // 存下来的话，高德恢复了这一单也还是直线
    }

    @Test
    void unknownCarPositionGivesNoPickupRoute() {
        when(tripQuery.freshPosition(DRIVER)).thenReturn(Optional.empty());
        order.setStatus(OrderStatus.ACCEPTED);
        assertThat(service.forPassenger(PASSENGER)).isEmpty();
        verifyNoInteractions(amap);
    }

    @Test
    void driverOnlyReadsWhatThePassengerAlreadyAskedFor() {
        order.setStatus(OrderStatus.EN_ROUTE_TO_PICKUP);
        assertThat(service.forDriver(DRIVER)).isEmpty();
        verifyNoInteractions(amap);   // 几千个模拟司机也不会花高德的额度

        route(OrderStatus.EN_ROUTE_TO_PICKUP);
        assertThat(service.forDriver(DRIVER).orElseThrow().points()).hasSize(4);
    }

    @Test
    void noRouteOnceTheTripIsOver() {
        when(orderService.currentOrderOfPassenger(PASSENGER)).thenReturn(null);
        when(orderService.currentOrderOfDriver(DRIVER)).thenReturn(null);
        assertThat(service.forPassenger(PASSENGER)).isEmpty();
        assertThat(service.forDriver(DRIVER)).isEmpty();
    }
}
