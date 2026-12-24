package com.caojie.ridedispatch.assistant.trip;

import com.caojie.ridedispatch.enums.OrderStatus;

// 行程进度。还没司机接单时 driver 为空；位置太旧或不需要距离时，后两个为空
public record TripProgress(Long orderId, OrderStatus status, String statusText,
                           String driver, Integer distanceMeters, Integer etaMinutes) {}