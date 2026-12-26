package com.caojie.ridedispatch.assistant.amap;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

// 不联网：拿一段高德返回的样子，看能不能接成一条线
class AmapRoutePointsTest {

    private final JsonMapper json = JsonMapper.builder().build();

    @Test
    void stepsAreJoinedIntoOneLine() {
        var body = json.readTree("""
                {"status":"1","route":{"paths":[{"steps":[
                  {"polyline":"116.461,39.909;116.462,39.909"},
                  {"polyline":[]},
                  {"polyline":"116.462,39.909;116.462,39.910"}
                ]}]}}""");
        // 两段相接的那个点只留一个；没有坐标的小段跳过
        assertThat(AmapClient.routePoints(body)).containsExactly(
                new double[]{116.461, 39.909}, new double[]{116.462, 39.909}, new double[]{116.462, 39.910});
    }

    @Test
    void noPathMeansNoPoints() {
        assertThat(AmapClient.routePoints(json.readTree("{\"status\":\"1\",\"route\":{\"paths\":[]}}"))).isEmpty();
        assertThat(AmapClient.routePoints(json.readTree("{\"status\":\"0\"}"))).isEmpty();
    }

    @Test
    void coordinatesAreCutToSixDecimals() {
        assertThat(AmapClient.lngLat(116.39712345678, 39.9)).isEqualTo("116.397123,39.900000");
    }
}
