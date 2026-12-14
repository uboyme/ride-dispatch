package com.caojie.ridedispatch.assistant.session;

import com.caojie.ridedispatch.assistant.amap.Place;
import com.caojie.ridedispatch.enums.ServiceType;

import java.math.BigDecimal;
import java.time.Instant;

// 下单前给乘客核对的卡片。确认时直接用卡里存的数据下单，不再重新理解一遍：看到什么就下什么
public record ConfirmCard(
        String id,
        long passengerId,       // 卡属于谁：确认时要校验，不能拿别人的卡下单
        Place from,
        Place to,
        ServiceType serviceType,
        double km,
        BigDecimal fee,
        int nearbyCount,
        Integer nearestMeters,  // null = 附近没有空闲司机
        Instant expiresAt       // 前端可以显示倒计时
) {}
