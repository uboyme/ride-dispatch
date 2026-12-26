package com.caojie.ridedispatch.assistant.amap;

import com.caojie.ridedispatch.assistant.place.PlaceResolver;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

// 要调真实的高德接口，设了 RUN_LIVE=true 才跑：平时跑全部测试时，网络一抖就红，会让人习惯性地忽略红灯
@EnabledIfEnvironmentVariable(named = "RUN_LIVE", matches = "true")
class AmapClientTest {

    private final AmapClient client = new AmapClient(
            new AmapProperties(System.getenv("AMAP_WEB_KEY"), "北京", Duration.ofSeconds(3)));

    @Test
    void inputTipsReturnsSeveralCandidatesWithCoordinates() {
        List<Place> places = client.inputTips("国贸");
        places.forEach(System.out::println);

        assertThat(places).hasSizeGreaterThanOrEqualTo(2);
        // 坐标要落在北京的大致范围内，防止经纬度拆反
        assertThat(places).allSatisfy(p -> {
            assertThat(p.lng()).isBetween(115.4, 117.6);
            assertThat(p.lat()).isBetween(39.4, 41.1);
        });
    }

    @Test
    void geocodeReturnsEmptyForUnknownAddress() {
        // 高德对查不到的地址返回 status=0 + ENGINE_RESPONSE_DATA_ERROR，应当被当作"没找到"
        assertThat(client.geocode("火星第三大街")).isEmpty();
    }

    @Test
    void resolveRealPlaces() {
        var resolver = new PlaceResolver(client);
        System.out.println("国贸 → " + resolver.resolve("国贸"));
        System.out.println("万达广场 → " + resolver.resolve("万达广场"));
    }

    @Test
    void drivingRouteFollowsTheRoad() {
        // 国贸 → 北京站，直线约 3 公里
        List<double[]> points = client.drivingRoute(116.461, 39.909, 116.427, 39.903);
        System.out.println("国贸 → 北京站，共 " + points.size() + " 个点");

        assertThat(points).hasSizeGreaterThan(10);   // 只有两三个点就是直线，没沿着马路走
        assertThat(points).allSatisfy(p -> {
            assertThat(p[0]).isBetween(116.3, 116.6);
            assertThat(p[1]).isBetween(39.8, 40.0);
        });
    }
}
