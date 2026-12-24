package com.caojie.ridedispatch.assistant.trip;

import com.caojie.ridedispatch.enums.OrderStatus;

import java.math.BigDecimal;

// 取消报价，也就是取消卡。乘客点确认时，前端调 POST /orders/{orderId}/cancel?maxFee={fee}
public record CancelQuote(Long orderId, OrderStatus status, boolean allowed, BigDecimal fee,
                          String startAddress, String endAddress) {}