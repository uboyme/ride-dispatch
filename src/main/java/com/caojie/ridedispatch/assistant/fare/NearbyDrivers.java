package com.caojie.ridedispatch.assistant.fare;

import com.caojie.ridedispatch.assistant.amap.Place;
import com.caojie.ridedispatch.config.RideDispatchProperties;
import com.caojie.ridedispatch.enums.ServiceType;
import com.caojie.ridedispatch.service.DriverService;
import org.springframework.data.geo.Distance;
import org.springframework.data.geo.GeoResult;
import org.springframework.data.geo.GeoResults;
import org.springframework.data.redis.connection.RedisGeoCommands;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.domain.geo.GeoReference;
import org.springframework.data.redis.domain.geo.Metrics;
import org.springframework.stereotype.Component;

import java.util.List;

// 起点附近的空闲司机：数量和最近距离，展示在确认卡上
@Component
public class NearbyDrivers {

    // 最多数到 20：超过 20 位对乘客来说都是"很多"，显示"20+"即可，不用把整片区域的司机都捞出来
    public static final int COUNT_LIMIT = 20;

    private final StringRedisTemplate redis;
    private final RideDispatchProperties properties;

    public NearbyDrivers(StringRedisTemplate redis, RideDispatchProperties properties) {
        this.redis = redis;
        this.properties = properties;
    }

    public Supply around(Place start, ServiceType serviceType) {
        GeoResults<RedisGeoCommands.GeoLocation<String>> results = redis.opsForGeo().search(
                properties.geoKey(serviceType),
                GeoReference.fromCoordinate(start.lng(), start.lat()),
                new Distance(properties.dispatchRadiusKm(), Metrics.KILOMETERS),
                RedisGeoCommands.GeoSearchCommandArgs.newGeoSearchArgs()
                        .includeDistance().sortAscending().limit(COUNT_LIMIT));
        if (results == null || results.getContent().isEmpty()) {
            return new Supply(0, null);
        }
        List<GeoResult<RedisGeoCommands.GeoLocation<String>>> found = results.getContent();

        // 一次查出这些司机的最后心跳时间：没心跳、或者超过失联时间没上报的，不算"附近的空闲司机"。
        // GEO 里可能残留幽灵（孤儿数据、模拟器被强杀、应用宕机期间没人清理），展示给乘客的数字要诚实
        Object[] ids = found.stream().map(r -> r.getContent().getName()).toArray();
        List<Double> beats = redis.opsForZSet().score(DriverService.HEARTBEAT_KEY, ids);
        long freshAfter = System.currentTimeMillis() - properties.heartbeatTimeoutSeconds() * 1000;

        int count = 0;
        Integer nearest = null;
        for (int i = 0; i < found.size(); i++) {
            Double beat = beats == null ? null : beats.get(i);
            if (beat == null || beat < freshAfter) {
                continue;
            }
            count++;
            if (nearest == null) {   // 结果按距离升序，第一个新鲜的就是最近的
                nearest = (int) Math.round(found.get(i).getDistance().getValue() * 1000);
            }
        }
        return new Supply(count, nearest);
    }

    // count 最多 20；nearestMeters 为 null 表示附近没有空闲司机
    public record Supply(int count, Integer nearestMeters) {}
}
