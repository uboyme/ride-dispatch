package com.caojie.ridedispatch.assistant.fare;

import com.caojie.ridedispatch.assistant.amap.Place;
import com.caojie.ridedispatch.config.RideDispatchProperties;
import com.caojie.ridedispatch.enums.ServiceType;
import org.springframework.data.geo.Distance;
import org.springframework.data.geo.GeoResults;
import org.springframework.data.redis.connection.RedisGeoCommands;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.domain.geo.GeoReference;
import org.springframework.data.redis.domain.geo.Metrics;
import org.springframework.stereotype.Component;

// 起点附近的空闲司机：数量和最近距离，展示在确认卡上
@Component
public class NearbyDrivers {

    // 最多数到 20：超过 20 位对乘客来说都是"很多"，显示"20+"即可，不用把整片区域的司机都捞出来
    static final int COUNT_LIMIT = 20;

    private final StringRedisTemplate redis;
    private final RideDispatchProperties properties;

    public NearbyDrivers(StringRedisTemplate redis, RideDispatchProperties properties) {
        this.redis = redis;
        this.properties = properties;
    }

    public Supply around(Place start, ServiceType serviceType) {
        // 和派单用同一个 key、同一个半径：展示的数字要和真实能派到的范围一致
        GeoResults<RedisGeoCommands.GeoLocation<String>> results = redis.opsForGeo().search(
                properties.geoKey(serviceType),
                GeoReference.fromCoordinate(start.lng(), start.lat()),
                new Distance(properties.dispatchRadiusKm(), Metrics.KILOMETERS),
                RedisGeoCommands.GeoSearchCommandArgs.newGeoSearchArgs()
                        .includeDistance().sortAscending().limit(COUNT_LIMIT));
        if (results == null || results.getContent().isEmpty()) {
            return new Supply(0, null);
        }
        // 结果按距离升序，第一个就是最近的；距离单位是公里，换成米
        double nearestKm = results.getContent().get(0).getDistance().getValue();
        return new Supply(results.getContent().size(), (int) Math.round(nearestKm * 1000));
    }

    // count 最多 20；nearestMeters 为 null 表示附近没有空闲司机
    public record Supply(int count, Integer nearestMeters) {}
}
