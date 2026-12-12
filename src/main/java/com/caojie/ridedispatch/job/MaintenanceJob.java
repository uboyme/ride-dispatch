package com.caojie.ridedispatch.job;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.caojie.ridedispatch.config.RideDispatchProperties;
import com.caojie.ridedispatch.entity.OrderReject;
import com.caojie.ridedispatch.entity.RideOrder;
import com.caojie.ridedispatch.enums.OrderStatus;
import com.caojie.ridedispatch.mapper.OrderRejectMapper;
import com.caojie.ridedispatch.mapper.RideOrderMapper;
import com.caojie.ridedispatch.service.DriverService;
import com.caojie.ridedispatch.service.LostDriverService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

/**
 * 维护任务：失联司机下线、清理已结束的旧订单。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MaintenanceJob {
    private static final int LOST_BATCH = 100;
    private static final int DELETE_BATCH = 1000;
    // 一次最多删 20 批（2 万行），剩下的下次再删：
    // 定时任务默认只有一个线程，删太久会挡住派单重试这些别的任务
    private static final int MAX_BATCHES_PER_RUN = 20;

    private final StringRedisTemplate redis;
    private final LostDriverService lostDriverService;
    private final RideOrderMapper orderMapper;
    private final OrderRejectMapper rejectMapper;
    private final RideDispatchProperties properties;

    // 心跳超时：找出最后上报时间早于"现在 - 超时"的司机，逐个处理
    @Scheduled(fixedDelayString = "${ride-dispatch.heartbeat-check-interval-ms:60000}")
    public void offlineLostDrivers() {
        long deadline = System.currentTimeMillis() - properties.heartbeatTimeoutSeconds() * 1000;
        Set<String> lost = redis.opsForZSet().rangeByScore(DriverService.HEARTBEAT_KEY, 0, deadline, 0, LOST_BATCH);
        if (lost == null) return;
        for (String id : lost) {
            try {
                lostDriverService.handle(Long.valueOf(id));
            } catch (Exception e) {
                log.error("处理失联司机 {} 失败", id, e);   // 一个出错不影响其他司机，下一轮还会再试
            }
        }
    }

    // 分批删除：每批先查 1000 个 id（走 (status, created_at) 索引），再按 id 删，每批都是一个很快提交的小事务
    @Scheduled(cron = "${ride-dispatch.order-cleanup-cron:0 17 * * * *}")
    public void cleanFinishedOrders() throws InterruptedException {
        if (properties.orderRetentionHours() <= 0) return;
        LocalDateTime before = LocalDateTime.now().minusHours(properties.orderRetentionHours());
        int total = 0;
        for (int batch = 0; batch < MAX_BATCHES_PER_RUN; batch++) {
            List<Long> ids = orderMapper.selectObjs(new LambdaQueryWrapper<RideOrder>()
                    .select(RideOrder::getId)
                    .in(RideOrder::getStatus, OrderStatus.COMPLETED, OrderStatus.CANCELLED)
                    .lt(RideOrder::getCreatedAt, before)
                    .last("LIMIT " + DELETE_BATCH));
            if (ids.isEmpty()) break;
            // 拒单记录只在订单进行中时有用，跟着订单一起删
            rejectMapper.delete(new LambdaQueryWrapper<OrderReject>().in(OrderReject::getOrderId, ids));
            orderMapper.deleteByIds(ids);
            total += ids.size();
            if (ids.size() < DELETE_BATCH) break;
            Thread.sleep(100);   // 批与批之间歇一下，把数据库让给正常请求
        }
        if (total > 0) log.info("清理已结束订单 {} 条（{} 小时以前）", total, properties.orderRetentionHours());
    }
}
