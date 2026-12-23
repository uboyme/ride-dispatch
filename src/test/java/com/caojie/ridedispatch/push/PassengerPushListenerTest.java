package com.caojie.ridedispatch.push;

import com.caojie.ridedispatch.entity.RideOrder;
import com.caojie.ridedispatch.enums.OrderStatus;
import com.caojie.ridedispatch.enums.ServiceType;
import com.caojie.ridedispatch.mapper.RideOrderMapper;
import com.caojie.ridedispatch.service.OrderStatusChangedEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.util.concurrent.ThreadLocalRandom;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PassengerPushListenerTest {

    @Autowired private ApplicationEventPublisher publisher;
    @Autowired private TransactionTemplate tx;
    @Autowired private RideOrderMapper orderMapper;
    // 换成假的推送中心，只看"有没有被叫去推"
    @MockitoBean private PassengerPushHub hub;

    private RideOrder order;

    @BeforeEach
    void insertOrder() {
        order = new RideOrder();
        // 随机乘客 id：进行中的订单每个乘客只能有一单，不和别的测试撞
        order.setPassengerId(3_000_000L + ThreadLocalRandom.current().nextInt(1_000_000));
        order.setServiceType(ServiceType.EXPRESS);
        order.setStatus(OrderStatus.EN_ROUTE_TO_PICKUP);
        order.setStartLng(new BigDecimal("116.397"));
        order.setStartLat(new BigDecimal("39.908"));
        order.setStartAddress("测试起点");
        order.setEndLng(new BigDecimal("116.461"));
        order.setEndLat(new BigDecimal("39.909"));
        order.setEndAddress("测试终点");
        orderMapper.insert(order);
    }

    @AfterEach
    void cleanup() {
        orderMapper.deleteById(order.getId());
    }

    private long passenger() {
        return order.getPassengerId();
    }

    @Test
    void pushesEvenWithoutTransaction() {
        // 出发、到达、上车都是单条 update、不开事务：没有 fallbackExecution 的话，这条推送会被丢掉
        publisher.publishEvent(new OrderStatusChangedEvent(order.getId(), OrderStatus.EN_ROUTE_TO_PICKUP));
        verify(hub).send(eq(passenger()), any(PassengerPush.class));
    }

    @Test
    void pushesOnlyAfterCommit() {
        tx.executeWithoutResult(status -> {
            publisher.publishEvent(new OrderStatusChangedEvent(order.getId(), OrderStatus.ARRIVED));
            verify(hub, never()).send(anyLong(), any());   // 事务还没提交：不能推
        });
        verify(hub).send(eq(passenger()), any(PassengerPush.class));
    }

    @Test
    void noPushWhenRolledBack() {
        tx.executeWithoutResult(status -> {
            publisher.publishEvent(new OrderStatusChangedEvent(order.getId(), OrderStatus.ARRIVED));
            status.setRollbackOnly();
        });
        // 不用 verifyNoInteractions：心跳是定时任务，可能刚好调用了假推送中心的 heartbeat
        verify(hub, never()).send(anyLong(), any());
    }
}