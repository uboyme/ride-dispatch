package com.caojie.ridedispatch.service;

// 事件：订单从司机手里被收回了。
// type：ORDER_TIMEOUT = 接单超时（司机已被设为离线）；ORDER_CANCELLED = 乘客取消
public record OrderRevokedEvent(Long orderId, Long driverId, String type) {
}