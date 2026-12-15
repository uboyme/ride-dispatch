package com.caojie.ridedispatch.assistant.place;

import com.caojie.ridedispatch.assistant.amap.AmapClient;
import com.caojie.ridedispatch.assistant.amap.Place;
import com.caojie.ridedispatch.assistant.place.Resolution.NeedChoice;
import com.caojie.ridedispatch.assistant.place.Resolution.NotFound;
import com.caojie.ridedispatch.assistant.place.Resolution.Resolved;
import com.caojie.ridedispatch.common.GeoUtils;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

// 把乘客说的地名变成一个确定的地点，或者决定要问乘客选哪个
@Component
public class PlaceResolver {

    // 500 米内算"同一个地方"：接驾点差这么多，司机到了打个电话就能找到人
    static final double SAME_PLACE_METERS = 500;
    // 只看前 5 个候选：高德按相关度排序，排得太后的多半是"国贸停车场"这类
    static final int CHECK_TOP = 5;
    // 最多给乘客 3 个选项：多了手机上不好挑
    static final int MAX_CHOICES = 3;

    private final AmapClient amapClient;

    public PlaceResolver(AmapClient amapClient) {
        this.amapClient = amapClient;
    }

    public Resolution resolve(String words) {
        return decide(amapClient.inputTips(words));
    }

    // 决策规则单独拿出来：不依赖高德，可以用固定数据测试
    static Resolution decide(List<Place> candidates) {
        if (candidates.isEmpty()) {
            return new NotFound();
        }
        Place first = candidates.get(0);
        boolean allClose = candidates.stream()
                .limit(CHECK_TOP)
                .allMatch(p -> GeoUtils.distanceMeters(first, p) <= SAME_PLACE_METERS);
        if (allClose) {
            return new Resolved(first);
        }
        return new NeedChoice(distinctPlaces(candidates));
    }

    // 挑出彼此相距超过 500 米的几个，避免给乘客"国贸商城"和"国贸商城北区"这种看着不同、其实是一处的选项
    private static List<Place> distinctPlaces(List<Place> candidates) {
        List<Place> choices = new ArrayList<>();
        for (Place p : candidates) {
            boolean farFromAll = choices.stream()
                    .allMatch(c -> GeoUtils.distanceMeters(c, p) > SAME_PLACE_METERS);
            if (farFromAll) {
                choices.add(p);
            }
            if (choices.size() == MAX_CHOICES) {
                break;
            }
        }
        return choices;
    }
}
