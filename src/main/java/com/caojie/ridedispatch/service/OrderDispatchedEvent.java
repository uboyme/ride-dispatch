package com.caojie.ridedispatch.service;

// 事件：订单已派给某个司机（发生在派单事务里）
public record OrderDispatchedEvent(Long orderId, Long driverId, long dispatchedAtMillis) {
}