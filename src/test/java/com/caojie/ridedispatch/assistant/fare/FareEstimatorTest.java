package com.caojie.ridedispatch.assistant.fare;

import com.caojie.ridedispatch.assistant.amap.Place;
import com.caojie.ridedispatch.enums.ServiceType;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

class FareEstimatorTest {

    private final FareEstimator estimator = new FareEstimator(new FareProperties(
            new BigDecimal("13.00"), 3, new BigDecimal("2.30"), 1.4, new BigDecimal("1.5")));

    private final Place guomao = new Place("国贸(地铁站)", "朝阳区", 116.461841, 39.909104);
    private final Place wangjing = new Place("望京SOHO", "朝阳区", 116.4806, 39.9965);
    private final Place mall = new Place("国贸商城", "朝阳区", 116.459288, 39.910882);

    @Test
    void shortTripChargesBaseFareOnly() {
        // 国贸地铁站到国贸商城只有几百米，在起步里程内
        assertThat(estimator.estimate(guomao, mall, ServiceType.EXPRESS).fee())
                .isEqualByComparingTo("13");
    }

    @Test
    void longTripAddsPerKm() {
        var e = estimator.estimate(guomao, wangjing, ServiceType.EXPRESS);
        System.out.println("国贸 → 望京SOHO：" + e);
        // 直线约 9.8 公里 × 1.4 ≈ 13.8 公里；13 + (13.8 − 3) × 2.3 ≈ 38
        assertThat(e.fee()).isBetween(new BigDecimal("35"), new BigDecimal("41"));
    }

    @Test
    void premiumIsOneAndHalfTimes() {
        var express = estimator.estimate(guomao, wangjing, ServiceType.EXPRESS).fee();
        var premium = estimator.estimate(guomao, wangjing, ServiceType.PREMIUM).fee();
        assertThat(premium.doubleValue()).isCloseTo(express.doubleValue() * 1.5, org.assertj.core.data.Offset.offset(1.0));
    }
}
