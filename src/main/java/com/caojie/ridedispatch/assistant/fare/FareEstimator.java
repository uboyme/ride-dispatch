package com.caojie.ridedispatch.assistant.fare;

import com.caojie.ridedispatch.assistant.amap.Place;
import com.caojie.ridedispatch.common.GeoUtils;
import com.caojie.ridedispatch.enums.ServiceType;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;

// 预估价：确认卡上展示，下单时写进订单的 estimated_fee
@Component
public class FareEstimator {

    private final FareProperties props;

    public FareEstimator(FareProperties props) {
        this.props = props;
    }

    public Estimate estimate(Place from, Place to, ServiceType serviceType) {
        double roadKm = GeoUtils.distanceMeters(from, to) / 1000 * props.detourFactor();

        BigDecimal fee = props.baseFare();
        double extraKm = roadKm - props.baseKm();
        if (extraKm > 0) {
            fee = fee.add(props.perKm().multiply(BigDecimal.valueOf(extraKm)));
        }
        if (serviceType == ServiceType.PREMIUM) {
            fee = fee.multiply(props.premiumMultiplier());
        }
        // 展示给乘客的是整数元，四舍五入
        return new Estimate(round1(roadKm), fee.setScale(0, RoundingMode.HALF_UP));
    }

    private static double round1(double v) {
        return Math.round(v * 10) / 10.0;
    }

    // 估出来的道路距离（公里，保留一位）和价格（元）
    public record Estimate(double km, BigDecimal fee) {}
}
