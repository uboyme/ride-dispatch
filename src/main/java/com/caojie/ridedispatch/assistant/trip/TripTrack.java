package com.caojie.ridedispatch.assistant.trip;

import com.caojie.ridedispatch.enums.OrderStatus;

// 地图上那辆车现在在哪，页面每 3 秒查一次，所以只放会变的东西。
// 还没司机接单、或者司机的位置太久没更新时，lng 和 lat 为空；不需要距离时（司机已到达），后两个为空
public record TripTrack(Long orderId, OrderStatus status, Double lng, Double lat,
                        Integer distanceMeters, Integer etaMinutes) {}