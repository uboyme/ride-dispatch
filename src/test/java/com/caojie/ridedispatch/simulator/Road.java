package com.caojie.ridedispatch.simulator;

import java.util.ArrayList;
import java.util.List;

/**
 * 车前面还没走的那段路：一串 [经度, 纬度]，第一个点就是车现在的位置。
 * 每次上报位置前往前走一截，走过的点就丢掉。
 */
final class Road {

    private final List<double[]> ahead;

    private Road(List<double[]> ahead) {
        this.ahead = ahead;
    }

    /** 没有路线时直着开过去 */
    static Road straight(double[] car, double[] target) {
        return new Road(new ArrayList<>(List.of(car.clone(), target.clone())));
    }

    /**
     * 拿到路线时车可能已经开出去一点了：从离车最近的那个点接上去，不倒车回路线的起点。
     */
    static Road along(double[] car, List<double[]> route) {
        int nearest = 0;
        for (int i = 1; i < route.size(); i++) {
            if (length(car, route.get(i)) < length(car, route.get(nearest))) nearest = i;
        }
        List<double[]> ahead = new ArrayList<>();
        ahead.add(car.clone());
        for (double[] p : route.subList(nearest, route.size())) ahead.add(p.clone());
        return new Road(ahead);
    }

    /**
     * 往前走剩余路程的 fraction（0～1），返回车的新位置；1 就是直接到终点。
     */
    double[] advance(double fraction) {
        double left = remaining() * Math.min(1, fraction);
        while (ahead.size() > 1) {
            double[] a = ahead.get(0), b = ahead.get(1);
            double segment = length(a, b);
            if (fraction < 1 && segment > left) {
                double t = left / segment;
                ahead.set(0, new double[]{a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t});
                break;
            }
            left -= segment;
            ahead.remove(0);
        }
        return ahead.get(0).clone();
    }

    double remaining() {
        double sum = 0;
        for (int i = 1; i < ahead.size(); i++) sum += length(ahead.get(i - 1), ahead.get(i));
        return sum;
    }

    // 只用来比较长短、按比例切路，不需要真实的米数：北京的纬度上，1 度经度约是 1 度纬度的 0.77
    private static double length(double[] a, double[] b) {
        return Math.hypot((a[0] - b[0]) * 0.77, a[1] - b[1]);
    }
}
