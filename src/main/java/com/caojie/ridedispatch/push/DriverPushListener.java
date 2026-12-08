package com.caojie.ridedispatch.push;

import com.caojie.ridedispatch.service.OrderDispatchedEvent;
import com.caojie.ridedispatch.service.OrderRevokedEvent;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

@Component
@RequiredArgsConstructor
public class DriverPushListener {
    private final DriverWebSocketHandler handler;

    // 和发延迟消息监听的是同一个事件：事务提交后才推，回滚了就不推
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onOrderDispatched(OrderDispatchedEvent event) {
        handler.send(event.driverId(), new DriverPush("NEW_ORDER", event.orderId(), event.dispatchedAtMillis()));
    }

    // 订单被收回（超时 / 乘客取消）：通知原来的司机
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onOrderRevoked(OrderRevokedEvent event) {
        handler.send(event.driverId(), new DriverPush(event.type(), event.orderId(), System.currentTimeMillis()));
    }
}