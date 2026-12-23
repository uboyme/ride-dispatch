package com.caojie.ridedispatch.push;

import com.caojie.ridedispatch.entity.Driver;
import com.caojie.ridedispatch.entity.RideOrder;
import com.caojie.ridedispatch.mapper.DriverMapper;
import com.caojie.ridedispatch.mapper.RideOrderMapper;
import com.caojie.ridedispatch.service.OrderStatusChangedEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

@Slf4j
@Component
@RequiredArgsConstructor
public class PassengerPushListener {

    private final RideOrderMapper orderMapper;
    private final DriverMapper driverMapper;
    private final PassengerPushHub hub;

    // AFTER_COMMIT：事务提交后才推。回滚了就不推，乘客不会收到"已接单"、结果其实没接上。
    // fallbackExecution = true：出发、到达、上车只有一条 update，不开事务。
    // 默认情况下，没有事务时发布的事件会被直接丢掉，这几个状态就永远推不出去
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onStatusChanged(OrderStatusChangedEvent event) {
        try {
            RideOrder order = orderMapper.selectById(event.orderId());
            if (order == null) return;
            Driver driver = order.getDriverId() == null ? null : driverMapper.selectById(order.getDriverId());
            // 用事件里的状态，不用刚查到的最新状态：司机连点"到达""上车"时，
            // 两条推送各说各的，不会都变成"行程中"
            String text = TripMessages.of(event.status(), order, driver);
            if (text == null) return;
            hub.send(order.getPassengerId(), new PassengerPush("TRIP_STATUS", order.getId(),
                    event.status().getCode(), event.status().getDesc(), text, System.currentTimeMillis()));
        } catch (RuntimeException e) {
            // 推送失败不能影响司机的操作：这里已经在提交之后，异常抛出去的话，
            // 司机那边会收到报错，可订单状态其实已经改好了
            log.warn("推送行程事件失败：orderId={}，{}", event.orderId(), e.toString());
        }
    }
}