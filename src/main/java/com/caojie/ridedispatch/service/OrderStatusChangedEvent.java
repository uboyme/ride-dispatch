package com.caojie.ridedispatch.service;

import com.caojie.ridedispatch.enums.OrderStatus;

// 订单状态变了，乘客需要知道。status 是这次变成的状态（不是查询时的最新状态，见 PassengerPushListener）
public record OrderStatusChangedEvent(Long orderId, OrderStatus status) {}