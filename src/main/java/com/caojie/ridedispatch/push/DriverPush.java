package com.caojie.ridedispatch.push;

// type：NEW_ORDER = 有新单；ORDER_TIMEOUT = 超时被收回、已被设为离线；ORDER_CANCELLED = 乘客取消
// eventAtMillis：事件发生的时间，用来测推送延迟
public record DriverPush(String type, Long orderId, long eventAtMillis) {
}