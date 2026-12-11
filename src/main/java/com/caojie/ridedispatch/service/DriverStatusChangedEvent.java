package com.caojie.ridedispatch.service;

// 事件：司机状态变了（MySQL 已改）。监听者在事务提交后删除 Redis 里的状态缓存
public record DriverStatusChangedEvent(Long driverId) {
}
