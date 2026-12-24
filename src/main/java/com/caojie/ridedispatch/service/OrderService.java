package com.caojie.ridedispatch.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.support.SFunction;
import com.caojie.ridedispatch.common.BizException;
import com.caojie.ridedispatch.common.ErrorCode;
import com.caojie.ridedispatch.config.RideDispatchProperties;
import com.caojie.ridedispatch.dto.CreateOrderRequest;
import com.caojie.ridedispatch.entity.Driver;
import com.caojie.ridedispatch.entity.OrderReject;
import com.caojie.ridedispatch.entity.RideOrder;
import com.caojie.ridedispatch.enums.*;
import com.caojie.ridedispatch.mapper.DriverMapper;
import com.caojie.ridedispatch.mapper.OrderRejectMapper;
import com.caojie.ridedispatch.mapper.RideOrderMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Slf4j
@Service
@RequiredArgsConstructor
public class OrderService {
    private final RideOrderMapper orderMapper;
    private final DriverMapper driverMapper;
    private final OrderRejectMapper rejectMapper;
    private final DispatchService dispatchService;
    private final RideDispatchProperties properties;
    private final ApplicationEventPublisher eventPublisher;

    // 普通下单接口：暂时没有预估价（以后把计价挪到这一层统一算）
    public RideOrder create(long passengerId, CreateOrderRequest req) {
        return create(passengerId, req, null, null);
    }

    // 乘客下单：创建订单，然后立刻派单
    // 不加事务：订单先落库，派单失败时订单停在待派单，由定时任务重试
    // requestId 是幂等键（可以为空）：同一乘客带同一个键重复下单，只生成一单，之后都返回那一单
    public RideOrder create(long passengerId, CreateOrderRequest req, BigDecimal estimatedFee, String requestId) {
        return create(passengerId, req, estimatedFee, requestId, true);
    }

    // canRetry：插入时遇到死锁或等锁超时，还能不能再来一次。只重试 1 次，第二次传 false，不会无限重试
    private RideOrder create(long passengerId, CreateOrderRequest req, BigDecimal estimatedFee, String requestId,
                             boolean canRetry) {
        // 幂等：这个请求已经下过单（重复点击、超时重试），直接返回那一单，不再派单
        RideOrder existing = findByRequestId(passengerId, requestId);
        if (existing != null) return existing;

        // 先查再插：这个乘客有没有还没结束的订单
        boolean hasOngoing = orderMapper.exists(new LambdaQueryWrapper<RideOrder>()
                .eq(RideOrder::getPassengerId, passengerId)
                .notIn(RideOrder::getStatus, OrderStatus.COMPLETED, OrderStatus.CANCELLED));
        // 不能直接报错：同一个请求并发提交时，别的线程可能刚刚插入成功，查到的"进行中订单"就是自己这个请求的
        if (hasOngoing) return existingOrThrow(passengerId, requestId);

        RideOrder order = new RideOrder();
        order.setPassengerId(passengerId);
        order.setRequestId(requestId);
        order.setServiceType(req.serviceType());
        order.setStartLng(req.startLng());
        order.setStartLat(req.startLat());
        order.setStartAddress(req.startAddress());
        order.setEndLng(req.endLng());
        order.setEndLat(req.endLat());
        order.setEndAddress(req.endAddress());
        order.setEstimatedFee(estimatedFee);
        order.setStatus(OrderStatus.PENDING_DISPATCH);
        try {
            orderMapper.insert(order);
        } catch (DuplicateKeyException e) {
            // 两种可能：同一个请求并发提交，撞了 uk_passenger_request；
            // 或者乘客有别的进行中订单，撞了 uk_ongoing_passenger。查一下幂等键就能分清
            return existingOrThrow(passengerId, requestId);
        } catch (PessimisticLockingFailureException e) {
            // 死锁（DeadlockLoser）和等锁超时（CannotAcquireLock）都是它的子类。
            // 连点下单时，几个请求同时检查唯一索引，会各拿一把共享锁、又都等对方放手才能插入，MySQL 只能让其中一个失败。
            // 唯一索引保证了只有一单，这里要保证的是失败的那个请求也拿到正确响应，而不是"系统繁忙"。
            // 失败的插入已经整个回滚，重来是安全的：开头按幂等键多半能查到别人刚插入的那一单，直接返回。
            // 只包住插入，不包住下面的派单：派单出错时订单已经落库，不能当成"没下单"重来
            if (!canRetry) throw e;
            log.warn("下单插入时锁冲突，重试一次：passengerId={}，{}", passengerId, e.getClass().getSimpleName());
            return create(passengerId, req, estimatedFee, requestId, false);
        }

        // 调用另一个 Bean 的方法，经过 Spring 代理，dispatch 上的事务才会生效
        dispatchService.dispatch(order.getId());
        return orderMapper.selectById(order.getId());
    }

    // 按幂等键找订单；没有键就不找
    public RideOrder findByRequestId(Long passengerId, String requestId) {
        if (requestId == null) return null;
        return orderMapper.selectOne(new LambdaQueryWrapper<RideOrder>()
                .eq(RideOrder::getPassengerId, passengerId)
                .eq(RideOrder::getRequestId, requestId));
    }

    // 发现"已有进行中的订单"时，先看是不是同一个请求下的：是就返回它（幂等），不是才报冲突
    private RideOrder existingOrThrow(Long passengerId, String requestId) {
        RideOrder existing = findByRequestId(passengerId, requestId);
        if (existing != null) return existing;
        throw new BizException(ErrorCode.PASSENGER_HAS_ONGOING_ORDER);
    }

    // 接单：已派单 → 已接单，必须是派给他的那一单
    @Transactional
    public void accept(Long orderId, Long driverId) {
        int rows = orderMapper.update(null, new LambdaUpdateWrapper<RideOrder>()
                .set(RideOrder::getStatus, OrderStatus.ACCEPTED)
                .set(RideOrder::getAcceptedAt, LocalDateTime.now())
                .eq(RideOrder::getId, orderId)
                .eq(RideOrder::getStatus, OrderStatus.DISPATCHED)
                .eq(RideOrder::getDriverId, driverId));
        if (rows == 0) throw new BizException(ErrorCode.ORDER_STATUS_CONFLICT, "当前订单不能接单");

        eventPublisher.publishEvent(new OrderStatusChangedEvent(orderId, OrderStatus.ACCEPTED));

        eventPublisher.publishEvent(new DriverStatusChangedEvent(driverId));

        driverMapper.update(null, new LambdaUpdateWrapper<Driver>()
                .set(Driver::getStatus, DriverStatus.IN_SERVICE)
                .eq(Driver::getId, driverId)
                .eq(Driver::getStatus, DriverStatus.DISPATCHED));
    }

    // 拒单：记录拒单，订单退回待派单，司机放回空闲，然后重新派单
    @Transactional
    public void reject(Long orderId, Long driverId) {
        int rows = orderMapper.update(null, new LambdaUpdateWrapper<RideOrder>()
                .set(RideOrder::getStatus, OrderStatus.PENDING_DISPATCH)
                .set(RideOrder::getDriverId, null)
                .eq(RideOrder::getId, orderId)
                .eq(RideOrder::getStatus, OrderStatus.DISPATCHED)
                .eq(RideOrder::getDriverId, driverId));
        if (rows == 0) throw new BizException(ErrorCode.ORDER_STATUS_CONFLICT, "当前订单不能拒单");

        OrderReject reject = new OrderReject();
        reject.setOrderId(orderId);
        reject.setDriverId(driverId);
        reject.setReason(RejectReason.DRIVER_REJECTED);
        rejectMapper.insert(reject);

        driverMapper.update(null, new LambdaUpdateWrapper<Driver>()
                .set(Driver::getStatus, DriverStatus.AVAILABLE)
                .eq(Driver::getId, driverId)
                .eq(Driver::getStatus, DriverStatus.DISPATCHED));

        eventPublisher.publishEvent(new DriverStatusChangedEvent(driverId));
        // 加入当前拒单事务一起提交
        dispatchService.dispatch(orderId);
    }

    // 通用的状态推进：只有当前状态对、并且是这单的司机，才能推进
    private void advance(Long orderId, Long driverId, OrderStatus from, OrderStatus to,
                         SFunction<RideOrder, LocalDateTime> timeField) {
        int rows = orderMapper.update(null, new LambdaUpdateWrapper<RideOrder>()
                .set(RideOrder::getStatus, to)
                .set(timeField, LocalDateTime.now())
                .eq(RideOrder::getId, orderId)
                .eq(RideOrder::getStatus, from)
                .eq(RideOrder::getDriverId, driverId));
        if (rows == 0) throw new BizException(ErrorCode.ORDER_STATUS_CONFLICT, "当前状态不能执行该操作");

        eventPublisher.publishEvent(new OrderStatusChangedEvent(orderId, to));

    }

    // 出发去接乘客：已接单 → 接驾中
    public void depart(Long orderId, Long driverId) {
        int rows = orderMapper.update(null, new LambdaUpdateWrapper<RideOrder>()
                .set(RideOrder::getStatus, OrderStatus.EN_ROUTE_TO_PICKUP)
                .eq(RideOrder::getId, orderId)
                .eq(RideOrder::getStatus, OrderStatus.ACCEPTED)
                .eq(RideOrder::getDriverId, driverId));
        if (rows == 0) throw new BizException(ErrorCode.ORDER_STATUS_CONFLICT, "当前状态不能出发");

        eventPublisher.publishEvent(new OrderStatusChangedEvent(orderId, OrderStatus.EN_ROUTE_TO_PICKUP));

    }

    // 到达上车点：接驾中 → 司机已到达
    public void arrive(Long orderId, Long driverId) {
        advance(orderId, driverId, OrderStatus.EN_ROUTE_TO_PICKUP, OrderStatus.ARRIVED, RideOrder::getArrivedAt);
    }

    // 乘客上车：司机已到达 → 行程中
    public void pickUp(Long orderId, Long driverId) {
        advance(orderId, driverId, OrderStatus.ARRIVED, OrderStatus.IN_PROGRESS, RideOrder::getPickedUpAt);
    }

    // 完成行程：行程中 → 已完成，司机恢复空闲
    @Transactional
    public void complete(Long orderId, Long driverId) {
        advance(orderId, driverId, OrderStatus.IN_PROGRESS, OrderStatus.COMPLETED, RideOrder::getCompletedAt);
        driverMapper.update(null, new LambdaUpdateWrapper<Driver>()
                .set(Driver::getStatus, DriverStatus.AVAILABLE)
                .eq(Driver::getId, driverId)
                .eq(Driver::getStatus, DriverStatus.IN_SERVICE));
        eventPublisher.publishEvent(new DriverStatusChangedEvent(driverId));
    }

    // 乘客取消订单。maxFee：他在取消卡上看到的取消费，实际费用超过它就不取消；null 表示不检查
    @Transactional
    public RideOrder cancel(Long orderId, Long passengerId, BigDecimal maxFee) {
        RideOrder order = orderMapper.selectById(orderId);
        // 只能取消自己的订单
        if (order == null || !order.getPassengerId().equals(passengerId)) {
            throw new BizException(ErrorCode.ORDER_NOT_FOUND);
        }
        OrderStatus status = order.getStatus();
        // 重复点"确认取消"：已经被他自己取消了，直接返回这一单，不报错
        if (status == OrderStatus.CANCELLED && order.getCancelBy() == CancelBy.PASSENGER) return order;
        if (!status.canCancel()) throw new BizException(ErrorCode.ORDER_STATUS_CONFLICT, "当前状态不能取消");

        BigDecimal fee = quoteCancelFee(order);
        // 看卡时免费、点下去时刚好过了免费时间：不能悄悄多收，让他看到新价格再决定
        if (maxFee != null && fee.compareTo(maxFee) > 0) {
            throw new BizException(ErrorCode.CANCEL_FEE_CHANGED);
        }
        // 条件更新：状态必须还是刚才读到的那个
        int rows = orderMapper.update(null, new LambdaUpdateWrapper<RideOrder>()
                .set(RideOrder::getStatus, OrderStatus.CANCELLED)
                .set(RideOrder::getCancelBy, CancelBy.PASSENGER)
                .set(RideOrder::getCancelReason, "乘客主动取消")
                .set(RideOrder::getCancelFee, fee)
                .set(RideOrder::getCancelledAt, LocalDateTime.now())
                .eq(RideOrder::getId, orderId)
                .eq(RideOrder::getStatus, status));
        if (rows == 0) throw new BizException(ErrorCode.ORDER_CHANGED);

        eventPublisher.publishEvent(new OrderStatusChangedEvent(orderId, OrderStatus.CANCELLED));

        // 有司机的话，把司机放回空闲
        if (order.getDriverId() != null) {
            driverMapper.update(null, new LambdaUpdateWrapper<Driver>()
                    .set(Driver::getStatus, DriverStatus.AVAILABLE)
                    .eq(Driver::getId, order.getDriverId())
                    .in(Driver::getStatus, DriverStatus.DISPATCHED, DriverStatus.IN_SERVICE));
            eventPublisher.publishEvent(new DriverStatusChangedEvent(order.getDriverId()));
            eventPublisher.publishEvent(new OrderRevokedEvent(orderId, order.getDriverId(), "ORDER_CANCELLED"));
        }
        return orderMapper.selectById(orderId);
    }

    // 接单超时：订单退回待派单，记一条超时拒单，司机设为离线
    // 司机不响应多半是没信号或人走开了，设为离线避免继续给他派单；他回来后需要手动重新上线
    @Transactional
    public boolean handleAcceptTimeout(Long orderId, Long driverId) {
        int rows = orderMapper.update(null, new LambdaUpdateWrapper<RideOrder>()
                .set(RideOrder::getStatus, OrderStatus.PENDING_DISPATCH)
                .set(RideOrder::getDriverId, null)
                .eq(RideOrder::getId, orderId)
                .eq(RideOrder::getStatus, OrderStatus.DISPATCHED)
                .eq(RideOrder::getDriverId, driverId));
        // 影响 0 行：司机刚好接单了，或者订单被乘客取消了，都不用处理
        if (rows == 0)  return false;

        OrderReject reject = new OrderReject();
        reject.setOrderId(orderId);
        reject.setDriverId(driverId);
        reject.setReason(RejectReason.TIMEOUT);
        rejectMapper.insert(reject);

        driverMapper.update(null, new LambdaUpdateWrapper<Driver>()
                .set(Driver::getStatus, DriverStatus.OFFLINE)
                .eq(Driver::getId, driverId)
                .eq(Driver::getStatus, DriverStatus.DISPATCHED));
        eventPublisher.publishEvent(new DriverStatusChangedEvent(driverId));
        eventPublisher.publishEvent(new OrderRevokedEvent(orderId, driverId, "ORDER_TIMEOUT"));
        return true;
    }

    // 查询司机当前进行中的订单（司机端轮询用）
    public RideOrder currentOrderOfDriver(Long driverId) {
        return orderMapper.selectOne(new LambdaQueryWrapper<RideOrder>()
                .eq(RideOrder::getDriverId, driverId)
                .in(RideOrder::getStatus,
                        OrderStatus.DISPATCHED, OrderStatus.ACCEPTED, OrderStatus.EN_ROUTE_TO_PICKUP,
                        OrderStatus.ARRIVED, OrderStatus.IN_PROGRESS)
                .orderByDesc(RideOrder::getId)
                .last("LIMIT 1"));
    }

    // 系统取消：待派单太久仍没有司机
    public void systemCancel(Long orderId) {
        int rows = orderMapper.update(null, new LambdaUpdateWrapper<RideOrder>()
                .set(RideOrder::getStatus, OrderStatus.CANCELLED)
                .set(RideOrder::getCancelBy, CancelBy.SYSTEM)
                .set(RideOrder::getCancelReason, "长时间无司机接单")
                .set(RideOrder::getCancelFee, BigDecimal.ZERO)
                .set(RideOrder::getCancelledAt, LocalDateTime.now())
                .eq(RideOrder::getId, orderId)
                .eq(RideOrder::getStatus, OrderStatus.PENDING_DISPATCH));
        if (rows > 0) {
            eventPublisher.publishEvent(new OrderStatusChangedEvent(orderId, OrderStatus.CANCELLED));
        }
    }

    // 计算取消费：状态决定能不能取消，时间决定收不收钱。
    // 助手的取消卡（TripQuery）和真正取消用的是同一个算法，两边不会对不上
    public BigDecimal quoteCancelFee(RideOrder order) {
        LocalDateTime now = LocalDateTime.now();
        OrderStatus status = order.getStatus();
        if (status.hasFreeCancellationWindow()
                && order.getAcceptedAt().plusMinutes(properties.freeCancellationMinutes()).isBefore(now)) {
            return properties.cancellationFee();
        }
        // 司机已到达，取消直接收费
        if (status == OrderStatus.ARRIVED) {
            return properties.cancellationFee();
        }
        return BigDecimal.ZERO;
    }

    // 乘客查自己的订单。别人的订单当作不存在：订单 id 是自增的，
    // 如果返回"无权限"，等于告诉对方"这个 id 的订单确实存在"，挨个试就能摸清所有订单（水平越权）
    public RideOrder getForPassenger(Long orderId, long passengerId) {
        RideOrder order = orderMapper.selectById(orderId);
        if (order == null || order.getPassengerId() != passengerId) {
            throw new BizException(ErrorCode.ORDER_NOT_FOUND);
        }
        return order;
    }

    // 乘客当前进行中的订单，没有返回 null。唯一索引 uk_ongoing_passenger 保证最多一单
    public RideOrder currentOrderOfPassenger(long passengerId) {
        return orderMapper.selectOne(new LambdaQueryWrapper<RideOrder>()
                .eq(RideOrder::getPassengerId, passengerId)
                .notIn(RideOrder::getStatus, OrderStatus.COMPLETED, OrderStatus.CANCELLED));
    }
}
