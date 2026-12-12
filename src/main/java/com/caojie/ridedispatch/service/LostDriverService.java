package com.caojie.ridedispatch.service;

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
            if (driver.getStatus() != DriverStatus.AVAILABLE) {
                int cancelled = orderMapper.update(null, new LambdaUpdateWrapper<RideOrder>()
                        .set(RideOrder::getStatus, OrderStatus.CANCELLED)
                        .set(RideOrder::getCancelBy, CancelBy.SYSTEM)
                        .set(RideOrder::getCancelReason, "司机失联")
                        .set(RideOrder::getCancelFee, BigDecimal.ZERO)
                        .set(RideOrder::getCancelledAt, LocalDateTime.now())
                        .eq(RideOrder::getDriverId, driverId)
                        .notIn(RideOrder::getStatus, OrderStatus.COMPLETED, OrderStatus.CANCELLED));
                log.warn("司机 {} 失联，系统取消了他手上的 {} 个订单", driverId, cancelled);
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
