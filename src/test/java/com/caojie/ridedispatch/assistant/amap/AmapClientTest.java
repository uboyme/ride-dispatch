package com.caojie.ridedispatch.assistant.amap;

import com.caojie.ridedispatch.assistant.place.PlaceResolver;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

// 要调真实的高德接口：没配 Key 就跳过，别人拉代码不会失败
@EnabledIfEnvironmentVariable(named = "AMAP_WEB_KEY", matches = ".+")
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
}
