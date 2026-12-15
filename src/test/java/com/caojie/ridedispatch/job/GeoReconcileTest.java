package com.caojie.ridedispatch.job;

import com.caojie.ridedispatch.config.RideDispatchProperties;
import com.caojie.ridedispatch.enums.ServiceType;
import com.caojie.ridedispatch.service.DriverService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.geo.Point;
import org.springframework.data.redis.core.StringRedisTemplate;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GeoReconcileTest {

    // 用不会和真实司机冲突的 ID
    private static final String ORPHAN = "990000001";
    private static final String NORMAL = "990000002";

    @Autowired private MaintenanceJob job;
    @Autowired private StringRedisTemplate redis;
    @Autowired private RideDispatchProperties properties;

    @Test
    void removesOnlyDriversWithoutHeartbeat() {
        String geoKey = properties.geoKey(ServiceType.EXPRESS);
        // 孤儿：只在 GEO 里，没有心跳（模拟那 2993 个幽灵）
        redis.opsForGeo().add(geoKey, new Point(116.40, 39.91), ORPHAN);
        // 正常司机：先有心跳，再进 GEO（和修过之后的 online 顺序一致）
        redis.opsForZSet().add(DriverService.HEARTBEAT_KEY, NORMAL, System.currentTimeMillis());
        redis.opsForGeo().add(geoKey, new Point(116.40, 39.91), NORMAL);

        job.reconcileGeo();

        assertThat(redis.opsForZSet().score(geoKey, ORPHAN)).isNull();      // 孤儿被移出
        assertThat(redis.opsForZSet().score(geoKey, NORMAL)).isNotNull();   // 正常司机保留
    }

    @AfterEach
    void cleanUp() {
        String geoKey = properties.geoKey(ServiceType.EXPRESS);
        redis.opsForZSet().remove(geoKey, ORPHAN, NORMAL);
        redis.opsForZSet().remove(DriverService.HEARTBEAT_KEY, NORMAL);
    }
}
