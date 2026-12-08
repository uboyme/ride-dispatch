package com.caojie.ridedispatch.mq;

import com.caojie.ridedispatch.service.AcceptTimeoutMetrics;
import com.caojie.ridedispatch.service.DispatchService;
import com.caojie.ridedispatch.service.OrderService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class AcceptTimeoutConsumer {
    private final OrderService orderService;
    private final DispatchService dispatchService;
    private final AcceptTimeoutMetrics metrics;

    // 方法正常返回才确认消息；抛异常会重试（配置见 application.yml）
    @RabbitListener(queues = DispatchMqConfig.TIMEOUT_QUEUE)
    public void onAcceptTimeout(AcceptTimeoutMessage msg) {
        // 条件更新：只有"订单还是已派单、还派给这个司机"才处理，重复消息、司机已接单都只影响 0 行
        boolean timedOut = orderService.handleAcceptTimeout(msg.orderId(), msg.driverId());
        if (!timedOut) return;

        long errorMs = metrics.record("mq", msg.dispatchedAtMillis());
        log.info("接单超时 orderId={} driverId={}，误差 {} ms，立即改派", msg.orderId(), msg.driverId(), errorMs);
        dispatchService.dispatch(msg.orderId());   // 不用再等下一轮扫描
    }
}