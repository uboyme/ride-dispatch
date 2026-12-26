package com.caojie.ridedispatch.assistant.trip;

import java.util.List;

// 地图上画的那条线。planned 为 false 表示高德没查到，只是起点到终点的一条直线，页面画成虚线
// points 里每个点是 [经度, 纬度]，高德地图的前端可以直接用
public record TripRoute(Leg leg, boolean planned, List<double[]> points) {

    // PICKUP：司机来接乘客；TRIP：从上车点到目的地
    public enum Leg { PICKUP, TRIP }
}