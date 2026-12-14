package com.caojie.ridedispatch.assistant.place;

import com.caojie.ridedispatch.assistant.amap.Place;
import com.caojie.ridedispatch.common.GeoUtils;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class PlaceResolverTest {

    // 上次真实查"国贸"得到的前三个，都在几百米内
    private final Place mall = new Place("国贸商城", "朝阳区", 116.459288, 39.910882);
    private final Place subway = new Place("国贸(地铁站)", "朝阳区", 116.461841, 39.909104);
    private final Place tower = new Place("国贸大厦", "朝阳区", 116.458443, 39.912666);

    // 三个相隔十几公里的"万达广场"（坐标是示意）
    private final Place cbd = new Place("万达广场(CBD店)", "朝阳区", 116.4735, 39.9077);
    private final Place tongzhou = new Place("万达广场(通州店)", "通州区", 116.6563, 39.9030);
    private final Place shijingshan = new Place("万达广场(石景山店)", "石景山区", 116.2202, 39.9056);

    @Test
    void nothingFound() {
        assertThat(PlaceResolver.decide(List.of())).isInstanceOf(Resolution.NotFound.class);
    }

    @Test
    void closeCandidatesPickFirstWithoutAsking() {
        Resolution r = PlaceResolver.decide(List.of(mall, subway, tower));
        assertThat(r).isEqualTo(new Resolution.Resolved(mall));
    }

    @Test
    void scatteredCandidatesAskPassenger() {
        Resolution r = PlaceResolver.decide(List.of(cbd, tongzhou, shijingshan));
        assertThat(r).isEqualTo(new Resolution.NeedChoice(List.of(cbd, tongzhou, shijingshan)));
    }

    @Test
    void choicesDoNotRepeatTheSamePlace() {
        // 国贸商城和国贸地铁站是一处，只应出现一个
        Resolution r = PlaceResolver.decide(List.of(mall, subway, tongzhou));
        assertThat(r).isEqualTo(new Resolution.NeedChoice(List.of(mall, tongzhou)));
    }

    @Test
    void distanceFromGuomaoToWangjingIsAboutTenKm() {
        Place wangjingSoho = new Place("望京SOHO", "朝阳区", 116.4806, 39.9965);
        double km = GeoUtils.distanceMeters(subway, wangjingSoho) / 1000;
        assertThat(km).isBetween(9.0, 11.0);
    }
}
