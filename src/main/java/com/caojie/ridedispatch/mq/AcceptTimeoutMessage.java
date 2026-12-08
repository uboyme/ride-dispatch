package com.caojie.ridedispatch.mq;

// 15 秒后检查：这一单是不是还派给这个司机、还没接
public record AcceptTimeoutMessage(Long orderId, Long driverId, long dispatchedAtMillis) {
}