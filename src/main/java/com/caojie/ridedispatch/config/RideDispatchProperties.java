package com.caojie.ridedispatch.config;

import com.caojie.ridedispatch.enums.ServiceType;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.math.BigDecimal;
//Spring 启动时从 application.yml 读出来的配置（取消费、派单半径、超时秒数……）
@ConfigurationProperties("ride-dispatch")
public record RideDispatchProperties(
        BigDecimal cancellationFee,
        long freeCancellationMinutes,
        double dispatchRadiusKm,
        int candidateDriverLimit,
        String geoKeyPrefix,
        long acceptTimeoutSeconds,
        long dispatchGiveUpMinutes) {

    public String geoKey(ServiceType serviceType) {
        return geoKeyPrefix + serviceType.getCode();
    }
}
