package com.caojie.ridedispatch.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.caojie.ridedispatch.config.RideDispatchProperties;
import com.caojie.ridedispatch.entity.Driver;
import com.caojie.ridedispatch.entity.RideOrder;
import com.caojie.ridedispatch.enums.CancelBy;
import com.caojie.ridedispatch.enums.DriverStatus;
import com.caojie.ridedispatch.enums.OrderStatus;
import com.caojie.ridedispatch.mapper.DriverMapper;
import com.caojie.ridedispatch.mapper.RideOrderMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 失联司机：超过心跳超时还没上报位置，就让他下线；手上有订单的，由系统取消（乘客不付钱）。
 * 防止"幽灵司机"：模拟器重启、司机手机没电时，数据库里的司机还是在线状态，却再也不上报，
 * 地图上一直留着不动的点，派单还会派给他、白等 15 秒。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LostDriverService {
    private final DriverMapper driverMapper;
    private final RideOrderMapper orderMapper;
    private final StringRedisTemplate redis;
    private final RideDispatchProperties properties;
    private final ApplicationEventPublisher eventPublisher;

    // 失联取消的原因，TripMessages 靠它区分"没人接单"和"司机失联"
    public static final String LOST_REASON = "司机失联";

    @Transactional
    public void handle(Long driverId) {
        // 再确认一次真的失联了：从定时任务查出来到现在，他可能刚好又上报了（网络抖了一下又恢复）
        Double last = redis.opsForZSet().score(DriverService.HEARTBEAT_KEY, driverId.toString());
        long deadline = System.currentTimeMillis() - properties.heartbeatTimeoutSeconds() * 1000;
        if (last != null && last > deadline) return;

        Driver driver = driverMapper.selectById(driverId);
        if (driver != null && driver.getStatus() != DriverStatus.OFFLINE) {
            // 条件是"状态还是刚才查到的那个"：如果这期间他的状态变了（被派了单、完成了订单），这次不动他
            int rows = driverMapper.update(null, new LambdaUpdateWrapper<Driver>()
                    .set(Driver::getStatus, DriverStatus.OFFLINE)
                    .eq(Driver::getId, driverId)
                    .eq(Driver::getStatus, driver.getStatus()));
            if (rows == 0) return;

            // 不是空闲 = 手上有订单（已派单或服务中）：系统取消，不收费
            // 不是空闲 = 手上有订单（已派单或服务中）：系统取消，不收费。
            // 先查出订单再逐个取消：要给每个乘客发"订单已取消"的推送，得知道是哪几单
            if (driver.getStatus() != DriverStatus.AVAILABLE) {
                List<RideOrder> active = orderMapper.selectList(new LambdaQueryWrapper<RideOrder>()
                        .eq(RideOrder::getDriverId, driverId)
                        .notIn(RideOrder::getStatus, OrderStatus.COMPLETED, OrderStatus.CANCELLED));
                for (RideOrder o : active) {
                    int cancelled = orderMapper.update(null, new LambdaUpdateWrapper<RideOrder>()
                            .set(RideOrder::getStatus, OrderStatus.CANCELLED)
                            .set(RideOrder::getCancelBy, CancelBy.SYSTEM)
                            .set(RideOrder::getCancelReason, LOST_REASON)
                            .set(RideOrder::getCancelFee, BigDecimal.ZERO)
                            .set(RideOrder::getCancelledAt, LocalDateTime.now())
                            .eq(RideOrder::getId, o.getId())
                            // 状态还是刚查到的那个才取消：这期间乘客自己取消了、或者行程刚好结束，都不动
                            .eq(RideOrder::getStatus, o.getStatus()));
                    if (cancelled > 0) {
                        eventPublisher.publishEvent(new OrderStatusChangedEvent(o.getId(), OrderStatus.CANCELLED));
                        log.warn("司机 {} 失联，系统取消订单 {}", driverId, o.getId());
                    }
                }
            }
            eventPublisher.publishEvent(new DriverStatusChangedEvent(driverId));
            redis.opsForGeo().remove(properties.geoKey(driver.getServiceType()), driverId.toString());
            log.warn("司机 {} 超过 {} 秒没上报位置，自动下线", driverId, properties.heartbeatTimeoutSeconds());
        }
        // 地图位置和心跳记录一起清掉（司机不存在或早已离线时也清，防止残留）
        redis.opsForHash().delete(DriverService.POSITION_KEY, driverId.toString());
        redis.opsForZSet().remove(DriverService.HEARTBEAT_KEY, driverId.toString());
    }
}
