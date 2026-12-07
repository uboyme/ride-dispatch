package com.caojie.ridedispatch.mq;

import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class RabbitCallbacks {
    private final RabbitTemplate rabbitTemplate;

    @PostConstruct
    void init() {
        // RabbitMQ 异步回复：ack = true 表示已收到并存好
        rabbitTemplate.setConfirmCallback((correlation, ack, cause) -> {
            if (!ack) {
                log.warn("消息未被 RabbitMQ 确认 id={} cause={}，由兜底扫描处理",
                        correlation == null ? null : correlation.getId(), cause);
            }
        });
        // 路由不到队列（比如路由键写错）时被退回
        rabbitTemplate.setReturnsCallback(returned ->
                log.error("消息路由失败 exchange={} routingKey={} reply={}",
                        returned.getExchange(), returned.getRoutingKey(), returned.getReplyText()));
    }
}