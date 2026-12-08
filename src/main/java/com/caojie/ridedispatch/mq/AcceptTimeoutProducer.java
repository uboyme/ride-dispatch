package com.caojie.ridedispatch.mq;

import com.caojie.ridedispatch.service.OrderDispatchedEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

@Slf4j
@Component
@RequiredArgsConstructor
public class AcceptTimeoutProducer {
    private final RabbitTemplate rabbitTemplate;

    // 派单事务提交之后才发
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onOrderDispatched(OrderDispatchedEvent event) {
        try {
            rabbitTemplate.convertAndSend(DispatchMqConfig.EXCHANGE, DispatchMqConfig.DELAY_ROUTING_KEY,
                    new AcceptTimeoutMessage(event.orderId(), event.driverId(), event.dispatchedAtMillis()),
                    new CorrelationData("order-" + event.orderId()));
        } catch (AmqpException e) {
            // 派单已经成功了，发消息失败不能让接口报错；漏掉的由兜底扫描处理
            log.warn("发送接单超时消息失败 orderId={}", event.orderId(), e);
        }
    }
}