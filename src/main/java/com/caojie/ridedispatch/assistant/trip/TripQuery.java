package com.caojie.ridedispatch.assistant.trip;

import com.caojie.ridedispatch.assistant.fare.FareProperties;
import com.caojie.ridedispatch.common.GeoUtils;
import com.caojie.ridedispatch.entity.Driver;
import com.caojie.ridedispatch.entity.RideOrder;
import com.caojie.ridedispatch.enums.OrderStatus;
import com.caojie.ridedispatch.mapper.DriverMapper;
import com.caojie.ridedispatch.push.TripMessages;
import com.caojie.ridedispatch.service.DriverService;
import com.caojie.ridedispatch.service.OrderService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.Optional;

// 乘客当前行程的查询，全部只读：查进度、算取消费。
// 参数只有 passengerId，而且来自 token：不接受订单号，模型被骗也查不到别人的单
@Component
@RequiredArgsConstructor
public class TripQuery {

    // 司机端每 3 秒上报一次，30 秒没更新说明信号断了：宁可不报距离，也不报一个错的
    private static final long STALE_MS = 30_000;
    // 市区平均车速，只用来估"大约几分钟"
    private static final double AVG_SPEED_KMH = 25;

    private final OrderService orderService;
    private final DriverMapper driverMapper;
    private final StringRedisTemplate redis;
    private final FareProperties fare;

    public Optional<TripProgress> progress(long passengerId) {
        RideOrder order = orderService.currentOrderOfPassenger(passengerId);
        if (order == null) return Optional.empty();

        OrderStatus status = order.getStatus();
        // 已派单但还没接单：和推送的规则一致，不告诉乘客派给了谁
        if (!accepted(status)) {
            return Optional.of(new TripProgress(order.getId(), status, "正在找司机", null, null, null));
        }
        String driver = TripMessages.driverDesc(driverMapper.selectById(order.getDriverId()));
        Integer meters = freshPosition(order.getDriverId()).map(p -> remainingMeters(order, p)).orElse(null);
        return Optional.of(new TripProgress(order.getId(), status, status.getDesc(), driver, meters, eta(meters)));
    }

    // 这一单的全貌，给页面用：刷新页面后靠它恢复，不能只靠推送（推送只发一次，刷新就没了）
    public Optional<CurrentTrip> current(long passengerId) {
        RideOrder o = orderService.currentOrderOfPassenger(passengerId);
        if (o == null) return Optional.empty();
        // 接单前不告诉乘客派给了谁，和推送的规则一致
        Driver d = accepted(o.getStatus()) ? driverMapper.selectById(o.getDriverId()) : null;
        boolean canCancel = o.getStatus().canCancel();
        return Optional.of(new CurrentTrip(o.getId(), o.getStatus(),
                o.getStartAddress(), o.getStartLng(), o.getStartLat(),
                o.getEndAddress(), o.getEndLng(), o.getEndLat(), o.getEstimatedFee(),
                d == null ? null : TripMessages.driverName(d),
                d == null ? null : d.getCarPlate(),
                d == null ? null : nz(d.getCarColor()) + nz(d.getCarModel()),
                canCancel, canCancel ? orderService.quoteCancelFee(o) : null));
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    // 司机现在在哪，给地图用。没有进行中的订单就是空：行程一结束，乘客就看不到司机的位置了
    public Optional<TripTrack> track(long passengerId) {
        RideOrder order = orderService.currentOrderOfPassenger(passengerId);
        if (order == null) return Optional.empty();

        // 接单之前不给位置：派给了谁还没定，那位司机也还没答应
        Position p = accepted(order.getStatus()) ? freshPosition(order.getDriverId()).orElse(null) : null;
        if (p == null) {
            return Optional.of(new TripTrack(order.getId(), order.getStatus(), null, null, null, null));
        }
        Integer meters = remainingMeters(order, p);
        return Optional.of(new TripTrack(order.getId(), order.getStatus(), p.lng(), p.lat(), meters, eta(meters)));
    }

    // 司机已经答应接这一单了
    private static boolean accepted(OrderStatus status) {
        return status != OrderStatus.PENDING_DISPATCH && status != OrderStatus.DISPATCHED;
    }

    public Optional<CancelQuote> cancelQuote(long passengerId) {
        RideOrder o = orderService.currentOrderOfPassenger(passengerId);
        if (o == null) return Optional.empty();
        boolean allowed = o.getStatus().canCancel();
        BigDecimal fee = allowed ? orderService.quoteCancelFee(o) : null;
        return Optional.of(new CancelQuote(o.getId(), o.getStatus(), allowed, fee,
                o.getStartAddress(), o.getEndAddress()));
    }
    // 不写 private：同一个包里的 TripRouteService 也要用
    record Position(double lng, double lat) {}

    // 司机最近一次上报的位置；太久没更新就当作没有，宁可不显示，也不显示一个错的
    Optional<Position> freshPosition(Long driverId) {
        String id = driverId.toString();
        Double last = redis.opsForZSet().score(DriverService.HEARTBEAT_KEY, id);
        if (last == null || System.currentTimeMillis() - last > STALE_MS) return Optional.empty();
        Object pos = redis.opsForHash().get(DriverService.POSITION_KEY, id);
        if (pos == null) return Optional.empty();
        String[] p = pos.toString().split(",");
        return Optional.of(new Position(Double.parseDouble(p[0]), Double.parseDouble(p[1])));
    }

    // 接驾时算到上车点，行程中算到目的地；已经到了就不用算。直线距离 × 绕路系数，和估价用同一个系数
    private Integer remainingMeters(RideOrder o, Position p) {
        if (o.getStatus() == OrderStatus.ARRIVED) return null;
        boolean onTrip = o.getStatus() == OrderStatus.IN_PROGRESS;
        double lng = (onTrip ? o.getEndLng() : o.getStartLng()).doubleValue();
        double lat = (onTrip ? o.getEndLat() : o.getStartLat()).doubleValue();
        return (int) Math.round(GeoUtils.distanceMeters(p.lng(), p.lat(), lng, lat) * fare.detourFactor());
    }

    private static Integer eta(Integer meters) {
        return meters == null ? null : Math.max(1, (int) Math.ceil(meters / 1000.0 / AVG_SPEED_KMH * 60));
    }
}