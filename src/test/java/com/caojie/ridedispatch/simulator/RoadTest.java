package com.caojie.ridedispatch.simulator;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class RoadTest {

    // 先向北，再向东
    private static final List<double[]> CORNER = List.of(
            new double[]{116.40, 39.90}, new double[]{116.40, 39.91}, new double[]{116.42, 39.91});

    @Test
    void carTurnsAtTheCornerInsteadOfCuttingAcross() {
        Road road = Road.along(new double[]{116.40, 39.90}, CORNER);
        double[] p = road.advance(0.2);
        assertThat(p[0]).isEqualTo(116.40, within(1e-9));   // 还在向北那一段
        assertThat(p[1]).isBetween(39.90, 39.91);
        p = road.advance(0.9);
        assertThat(p[1]).isEqualTo(39.91, within(1e-9));    // 已经拐到向东那一段
        assertThat(p[0]).isBetween(116.40, 116.42);
    }

    @Test
    void lastStepArrivesExactly() {
        Road road = Road.along(new double[]{116.40, 39.90}, CORNER);
        road.advance(0.3);
        assertThat(road.advance(1)).containsExactly(116.42, 39.91);
        assertThat(road.remaining()).isZero();
        assertThat(road.advance(0.5)).containsExactly(116.42, 39.91);   // 到了就不动
    }

    @Test
    void equalStepsMoveAtConstantSpeed() {
        // 剩 4 步：每步走剩余的 1/4、1/3、1/2、1，每次走的距离应该一样
        Road road = Road.along(new double[]{116.40, 39.90}, CORNER);
        double total = road.remaining();
        for (int left = 4; left >= 1; left--) {
            road.advance(1.0 / left);
            assertThat(road.remaining()).isEqualTo(total * (left - 1) / 4, within(1e-9));
        }
    }

    @Test
    void joinsTheRouteAheadInsteadOfGoingBack() {
        // 路线晚了一点才拿到，车已经在拐角附近
        double[] car = {116.401, 39.9105};
        Road road = Road.along(car, CORNER);
        double before = road.remaining();
        assertThat(before).isLessThan(Road.along(new double[]{116.40, 39.90}, CORNER).remaining());
        assertThat(road.advance(1)).containsExactly(116.42, 39.91);
    }

    @Test
    void straightWhenThereIsNoRoute() {
        double[] p = Road.straight(new double[]{116.40, 39.90}, new double[]{116.42, 39.92}).advance(0.5);
        assertThat(p[0]).isEqualTo(116.41, within(1e-9));
        assertThat(p[1]).isEqualTo(39.91, within(1e-9));
    }
}
