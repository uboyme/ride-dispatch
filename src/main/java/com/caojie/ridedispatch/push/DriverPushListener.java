package com.caojie.ridedispatch.push;

import com.caojie.ridedispatch.service.OrderDispatchedEvent;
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
}