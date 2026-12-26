package com.caojie.ridedispatch.assistant.trip;

import com.caojie.ridedispatch.assistant.amap.AmapClient;
import com.caojie.ridedispatch.assistant.trip.TripQuery.Position;
import com.caojie.ridedispatch.assistant.trip.TripRoute.Leg;
import com.caojie.ridedispatch.common.BizException;
import com.caojie.ridedispatch.entity.RideOrder;
import com.caojie.ridedispatch.enums.OrderStatus;
import com.caojie.ridedispatch.service.OrderService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

// 这一单沿着马路怎么走。一单只有两段：司机来接、送到目的地，每段只查一次高德，查到就存 Redis
@Service
@RequiredArgsConstructor
public class TripRouteService {

    private static final String KEY = "trip:route:";
    // 比一趟行程长就行，过期自动清掉
    private static final Duration TTL = Duration.ofHours(2);

    private final OrderService orderService;
    private final TripQuery tripQuery;
    private final AmapClient amap;
    private final StringRedisTemplate redis;
    private final JsonMapper json;

    // 乘客的地图用。没有进行中的订单、或者要接驾但不知道司机在哪时为空
    public Optional<TripRoute> forPassenger(long passengerId) {
        RideOrder order = orderService.currentOrderOfPassenger(passengerId);
        if (order == null) return Optional.empty();

        Leg leg = legOf(order.getStatus());
        Optional<TripRoute> saved = load(order.getId(), leg);
        if (saved.isPresent()) return saved;

        Position start = new Position(order.getStartLng().doubleValue(), order.getStartLat().doubleValue());
        Position end = new Position(order.getEndLng().doubleValue(), order.getEndLat().doubleValue());
        if (leg == Leg.TRIP) return Optional.of(plan(order.getId(), leg, start, end));
        return tripQuery.freshPosition(order.getDriverId()).map(car -> plan(order.getId(), leg, car, start));
    }

    // 司机端用：只读已经查好的，自己不去查高德。
    // 压测时有几千个模拟司机，每个都去查，高德的免费额度很快就没了；没有就返回空
    public Optional<TripRoute> forDriver(long driverId) {
        RideOrder order = orderService.currentOrderOfDriver(driverId);
        if (order == null) return Optional.empty();
        return load(order.getId(), legOf(order.getStatus()));
    }

    // 接单后、到达前，画司机来接的路；其他时候都画起点到目的地的路（还没人接单时，乘客也想看看怎么走）
    private static Leg legOf(OrderStatus status) {
        return status == OrderStatus.ACCEPTED || status == OrderStatus.EN_ROUTE_TO_PICKUP ? Leg.PICKUP : Leg.TRIP;
    }

    private TripRoute plan(Long orderId, Leg leg, Position from, Position to) {
        List<double[]> road = drivingRoute(from, to);
        // 高德的路线从最近的马路开始、到最近的马路结束，补上真正的起点和终点，车才会停在乘客面前
        List<double[]> points = new ArrayList<>();
        points.add(new double[]{from.lng(), from.lat()});
        points.addAll(road);
        points.add(new double[]{to.lng(), to.lat()});

        TripRoute route = new TripRoute(leg, !road.isEmpty(), points);
        // 直线不存：高德可能只是抖了一下，下次再查就有真的路线了
        if (route.planned()) {
            redis.opsForValue().set(key(orderId, leg), json.writeValueAsString(route), TTL);
        }
        return route;
    }

    // 查不到路线只是地图不好看，不能让整个页面报错，所以当作"没有路"，由上面画直线
    private List<double[]> drivingRoute(Position from, Position to) {
        try {
            return amap.drivingRoute(from.lng(), from.lat(), to.lng(), to.lat());
        } catch (BizException e) {
            return List.of();   // 失败原因 AmapClient 已经记过日志
        }
    }

    private Optional<TripRoute> load(Long orderId, Leg leg) {
        String s = redis.opsForValue().get(key(orderId, leg));
        return Optional.ofNullable(s).map(v -> json.readValue(v, TripRoute.class));
    }

    private static String key(Long orderId, Leg leg) {
        return KEY + orderId + ":" + leg;
    }
}