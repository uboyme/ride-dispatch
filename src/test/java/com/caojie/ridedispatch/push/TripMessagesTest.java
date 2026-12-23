package com.caojie.ridedispatch.push;

import com.caojie.ridedispatch.entity.Driver;
import com.caojie.ridedispatch.entity.RideOrder;
import com.caojie.ridedispatch.enums.CancelBy;
import com.caojie.ridedispatch.enums.OrderStatus;
import com.caojie.ridedispatch.service.LostDriverService;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

class TripMessagesTest {

    private final RideOrder order = new RideOrder();

    private static Driver driver() {
        Driver d = new Driver();
        d.setName("张三");
        d.setCarColor("白色");
        d.setCarModel("比亚迪秦");
        d.setCarPlate("京A12345");
        return d;
    }

    @Test
    void acceptedShowsDriverAndCar() {
        assertThat(TripMessages.of(OrderStatus.ACCEPTED, order, driver()))
                .isEqualTo("司机已接单：张师傅，白色比亚迪秦，车牌 京A12345。");
    }

    @Test
    void missingDriverInfoDoesNotBreak() {
        assertThat(TripMessages.of(OrderStatus.ACCEPTED, order, null)).contains("订单里查看");
        assertThat(TripMessages.of(OrderStatus.ARRIVED, order, new Driver())).contains("订单里查看");
    }

    @Test
    void cancelledTellsWhetherCharged() {
        order.setCancelBy(CancelBy.PASSENGER);
        order.setCancelFee(new BigDecimal("5.00"));
        assertThat(TripMessages.of(OrderStatus.CANCELLED, order, null)).isEqualTo("订单已取消，收取取消费 5 元。");

        order.setCancelFee(BigDecimal.ZERO);
        assertThat(TripMessages.of(OrderStatus.CANCELLED, order, null)).contains("没有收取任何费用");

        order.setCancelBy(CancelBy.SYSTEM);
        assertThat(TripMessages.of(OrderStatus.CANCELLED, order, null)).startsWith("长时间没有司机接单");

        order.setCancelReason(LostDriverService.LOST_REASON);
        assertThat(TripMessages.of(OrderStatus.CANCELLED, order, null)).startsWith("司机暂时联系不上");
    }

    @Test
    void dispatchingIsNotPushed() {
        assertThat(TripMessages.of(OrderStatus.PENDING_DISPATCH, order, null)).isNull();
        assertThat(TripMessages.of(OrderStatus.DISPATCHED, order, null)).isNull();
    }
}