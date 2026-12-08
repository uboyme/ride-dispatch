package com.caojie.ridedispatch.job;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.caojie.ridedispatch.config.RideDispatchProperties;
import com.caojie.ridedispatch.entity.RideOrder;
import com.caojie.ridedispatch.enums.OrderStatus;
import com.caojie.ridedispatch.mapper.RideOrderMapper;
import com.caojie.ridedispatch.service.AcceptTimeoutMetrics;
import com.caojie.ridedispatch.service.DispatchService;
import com.caojie.ridedispatch.service.OrderService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

/**
 * 派单定时任务：重试派不出去的订单；接单超时由延迟消息处理，这里只做兜底。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DispatchJob {
    private static final int BATCH_SIZE = 100;

    private final RideOrderMapper orderMapper;
    private final OrderService orderService;
    private final DispatchService dispatchService;
    private final RideDispatchProperties properties;
    private final AcceptTimeoutMetrics metrics;

    // 接单超时的兜底：正常由延迟消息在第 15 秒处理，这里只捡消息丢失的订单
    @Scheduled(fixedDelayString = "${ride-dispatch.timeout-fallback-interval-ms:30000}")
    public void handleAcceptTimeouts() {
        // 超时 + 余量：只处理消息早就该处理、却还没处理的订单
        LocalDateTime deadline = LocalDateTime.now().minusSeconds(
                properties.acceptTimeoutSeconds() + properties.timeoutFallbackGraceSeconds());
        List<RideOrder> timeouts = orderMapper.selectList(new LambdaQueryWrapper<RideOrder>()
                .eq(RideOrder::getStatus, OrderStatus.DISPATCHED)
                .lt(RideOrder::getDispatchedAt, deadline)
                .last("LIMIT " + BATCH_SIZE));
        for (RideOrder order : timeouts) {
            try {
                if (orderService.handleAcceptTimeout(order.getId(), order.getDriverId())) {
                    long dispatchedAt = order.getDispatchedAt()
                            .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
                    metrics.record("scan", dispatchedAt);
                    // 正常情况下不该走到这里；出现这条日志，说明有消息丢了
                    log.warn("兜底扫描处理了接单超时 orderId={}，延迟消息可能丢失", order.getId());
                }
            } catch (Exception e) {
                // 单个订单出错不影响其他订单，下一轮会再试
                log.warn("处理接单超时失败 orderId={}", order.getId(), e);
            }
        }
    }

    // 2. 还在待派单的订单：太久就系统取消，否则重试派单
    // 查询条件 status + ORDER BY created_at 正好用上联合索引 idx_status_created
    @Scheduled(fixedDelayString = "${ride-dispatch.pending-retry-interval-ms:5000}")
    public void retryPendingOrders() {
        LocalDateTime giveUpBefore = LocalDateTime.now().minusMinutes(properties.dispatchGiveUpMinutes());
        List<RideOrder> pending = orderMapper.selectList(new LambdaQueryWrapper<RideOrder>()
                .eq(RideOrder::getStatus, OrderStatus.PENDING_DISPATCH)
                .orderByAsc(RideOrder::getCreatedAt)
                .last("LIMIT " + BATCH_SIZE));
        for (RideOrder order : pending) {
            try {
                if (order.getCreatedAt().isBefore(giveUpBefore)) {
                    orderService.systemCancel(order.getId());
                } else {
                    dispatchService.dispatch(order.getId());
                }
            } catch (Exception e) {
                log.warn("重试派单失败 orderId={}", order.getId(), e);
            }
        }
    }
}
