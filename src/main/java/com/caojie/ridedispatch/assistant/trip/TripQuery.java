package com.caojie.ridedispatch.assistant.trip;

import com.caojie.ridedispatch.assistant.fare.FareProperties;
import com.caojie.ridedispatch.common.GeoUtils;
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
        if (status == OrderStatus.PENDING_DISPATCH || status == OrderStatus.DISPATCHED) {
            return Optional.of(new TripProgress(order.getId(), status, "正在找司机", null, null, null));
        }
        String driver = TripMessages.driverDesc(driverMapper.selectById(order.getDriverId()));
        Integer meters = remainingMeters(order);
        Integer eta = meters == null ? null
                : Math.max(1, (int) Math.ceil(meters / 1000.0 / AVG_SPEED_KMH * 60));
        return Optional.of(new TripProgress(order.getId(), status, status.getDesc(), driver, meters, eta));
    }

    public Optional<CancelQuote> cancelQuote(long passengerId) {
        RideOrder o = orderService.currentOrderOfPassenger(passengerId);
        if (o == null) return Optional.empty();
        boolean allowed = o.getStatus().canCancel();
        BigDecimal fee = allowed ? orderService.quoteCancelFee(o) : null;
        return Optional.of(new CancelQuote(o.getId(), o.getStatus(), allowed, fee,
                o.getStartAddress(), o.getEndAddress()));
    }

    // 接驾时算到上车点，行程中算到目的地。直线距离 × 绕路系数，和估价用同一个系数
    private Integer remainingMeters(RideOrder o) {
        if (o.getStatus() == OrderStatus.ARRIVED) return null;
        String driverId = o.getDriverId().toString();
        Double last = redis.opsForZSet().score(DriverService.HEARTBEAT_KEY, driverId);
        if (last == null || System.currentTimeMillis() - last > STALE_MS) return null;
        Object pos = redis.opsForHash().get(DriverService.POSITION_KEY, driverId);
        if (pos == null) return null;

        String[] p = pos.toString().split(",");
        boolean onTrip = o.getStatus() == OrderStatus.IN_PROGRESS;
        double lng = (onTrip ? o.getEndLng() : o.getStartLng()).doubleValue();
        double lat = (onTrip ? o.getEndLat() : o.getStartLat()).doubleValue();
        double straight = GeoUtils.distanceMeters(Double.parseDouble(p[0]), Double.parseDouble(p[1]), lng, lat);
        return (int) Math.round(straight * fare.detourFactor());
    }
}