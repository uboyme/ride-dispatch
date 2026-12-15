package com.caojie.ridedispatch.common;

import com.caojie.ridedispatch.assistant.amap.Place;

// 两点间的球面距离（半正矢公式）。地球是球，不能把经纬度当平面坐标直接勾股
public final class GeoUtils {

    private static final double EARTH_RADIUS_METERS = 6_371_000;

    private GeoUtils() {}

    public static double distanceMeters(double lng1, double lat1, double lng2, double lat2) {
        double dLat = Math.toRadians(lat2 - lat1);
        double dLng = Math.toRadians(lng2 - lng1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLng / 2) * Math.sin(dLng / 2);
        return 2 * EARTH_RADIUS_METERS * Math.asin(Math.sqrt(a));
    }

    public static double distanceMeters(Place a, Place b) {
        return distanceMeters(a.lng(), a.lat(), b.lng(), b.lat());
    }
}
