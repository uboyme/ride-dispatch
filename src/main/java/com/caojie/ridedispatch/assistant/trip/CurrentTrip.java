package com.caojie.ridedispatch.assistant.trip;

import com.caojie.ridedispatch.enums.OrderStatus;

import java.math.BigDecimal;

// 我现在这一单的全貌：页面刚打开、刷新、或者状态变化时查一次，之后只查 TripTrack。
// 没有司机接单时，司机和车的三项为空；不能取消时 cancelFee 为空
public record CurrentTrip(Long orderId, OrderStatus status,
                          String startAddress, BigDecimal startLng, BigDecimal startLat,
                          String endAddress, BigDecimal endLng, BigDecimal endLat,
                          BigDecimal fee, String driverName, String carPlate, String carDesc,
                          boolean canCancel, BigDecimal cancelFee) {}
