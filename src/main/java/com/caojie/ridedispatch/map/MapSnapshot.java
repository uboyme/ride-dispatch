package com.caojie.ridedispatch.map;

import com.caojie.ridedispatch.enums.DriverStatus;
import com.caojie.ridedispatch.enums.OrderStatus;

import java.util.List;

// 地图快照：在线司机的位置和状态 + 还没上车的订单 + 汇总数字
public record MapSnapshot(long generatedAt, List<DriverDot> drivers, List<OrderDot> orders, Stats stats) {

    public record DriverDot(long id, double lng, double lat, DriverStatus status) {}

    // 订单画在乘客上车点；driverId 不为空时，前端画一条线连到司机
    public record OrderDot(long id, OrderStatus status, double lng, double lat, Long driverId) {}

    public record Stats(int online, int available, int dispatched, int inService,
                        int pendingOrders, int pickupOrders) {}
}