package com.caojie.ridedispatch.service;

import com.caojie.ridedispatch.common.BizException;
import com.caojie.ridedispatch.common.ErrorCode;
import com.caojie.ridedispatch.entity.RideOrder;
import com.caojie.ridedispatch.enums.OrderStatus;
import com.caojie.ridedispatch.enums.ServiceType;
import com.caojie.ridedispatch.mapper.RideOrderMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.concurrent.ThreadLocalRandom;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class OrderCancelFeeTest {

    @Autowired private OrderService orderService;
    @Autowired private RideOrderMapper orderMapper;
    private RideOrder order;

    @BeforeEach
    void acceptedTenMinutesAgo() {   // 早就过了 3 分钟免费取消时间
        order = new RideOrder();
        order.setPassengerId(4_000_000L + ThreadLocalRandom.current().nextInt(1_000_000));
        order.setServiceType(ServiceType.EXPRESS);
        order.setStatus(OrderStatus.ACCEPTED);
        order.setAcceptedAt(LocalDateTime.now().minusMinutes(10));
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

    @Test
    void neverChargesMoreThanShown() {
        // 卡上写的是 0 元，现在要收 5 元：不取消，订单原样
        assertThatThrownBy(() -> orderService.cancel(order.getId(), order.getPassengerId(), BigDecimal.ZERO))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.CANCEL_FEE_CHANGED));
        assertThat(orderMapper.selectById(order.getId()).getStatus()).isEqualTo(OrderStatus.ACCEPTED);
    }

    @Test
    void cancelsAtShownFeeAndRepeatReturnsSameOrder() {
        BigDecimal shown = new BigDecimal("5");
        RideOrder first = orderService.cancel(order.getId(), order.getPassengerId(), shown);
        assertThat(first.getStatus()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(first.getCancelFee()).isEqualByComparingTo(shown);

        RideOrder again = orderService.cancel(order.getId(), order.getPassengerId(), shown);
        assertThat(again.getId()).isEqualTo(first.getId());
        assertThat(again.getCancelledAt()).isEqualTo(first.getCancelledAt());   // 没有再取消一次
    }
}