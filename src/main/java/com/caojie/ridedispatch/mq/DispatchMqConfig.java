package com.caojie.ridedispatch.mq;

import com.caojie.ridedispatch.config.RideDispatchProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.amqp.core.*;
import org.springframework.amqp.support.converter.JacksonJsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@RequiredArgsConstructor
public class DispatchMqConfig {
    public static final String EXCHANGE = "ride.dispatch";
    // 延迟队列：没有消费者，消息在这里等到过期
    public static final String DELAY_QUEUE = "ride.accept-timeout.delay";
    public static final String DELAY_ROUTING_KEY = "accept-timeout.delay";
    // 超时队列：过期的消息被转到这里，消费者监听它
    public static final String TIMEOUT_QUEUE = "ride.accept-timeout";
    public static final String TIMEOUT_ROUTING_KEY = "accept-timeout";

    private final RideDispatchProperties properties;

    @Bean
    DirectExchange dispatchExchange() {
        return new DirectExchange(EXCHANGE);   // 默认持久化
    }

    // 注意：队列参数创建后不能改。以后改了超时时间，要先在管理页面删掉这个队列再启动，
    // 否则启动时会报 PRECONDITION_FAILED（参数和已有队列不一致）
    @Bean
    Queue acceptTimeoutDelayQueue() {
        return QueueBuilder.durable(DELAY_QUEUE)
                .ttl((int) (properties.acceptTimeoutSeconds() * 1000))  // 整个队列统一 15 秒过期
                .deadLetterExchange(EXCHANGE)                          // 过期后转给这个交换机
                .deadLetterRoutingKey(TIMEOUT_ROUTING_KEY)             // 用这个路由键，路由到超时队列
                .build();
    }

    @Bean
    Queue acceptTimeoutQueue() {
        return QueueBuilder.durable(TIMEOUT_QUEUE).build();
    }

    @Bean
    Binding delayBinding() {
        return BindingBuilder.bind(acceptTimeoutDelayQueue()).to(dispatchExchange()).with(DELAY_ROUTING_KEY);
    }

    @Bean
    Binding timeoutBinding() {
        return BindingBuilder.bind(acceptTimeoutQueue()).to(dispatchExchange()).with(TIMEOUT_ROUTING_KEY);
    }

    // 消息用 JSON 格式（默认是 Java 序列化，不可读，也有安全风险）。Boot 会自动用到 RabbitTemplate 和消费者上
    @Bean
    MessageConverter messageConverter() {
        return new JacksonJsonMessageConverter("com.caojie.ridedispatch.mq");   // 只信任这个包里的类型
    }
}