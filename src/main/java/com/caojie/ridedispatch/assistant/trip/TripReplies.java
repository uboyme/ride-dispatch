package com.caojie.ridedispatch.assistant.trip;

import com.caojie.ridedispatch.enums.OrderStatus;

import java.util.Locale;

// 进度和取消的回复文案。数据是确定的，用模板拼，不调模型
public final class TripReplies {

    private TripReplies() {}

    public static String progress(TripProgress p) {
        return switch (p.status()) {
            case ACCEPTED -> "司机已接单：" + p.driver() + "。" + distance(p, "离你");
            case EN_ROUTE_TO_PICKUP -> "司机正在赶来接你：" + p.driver() + "。" + distance(p, "离你");
            case ARRIVED -> "司机已经到上车点了：" + p.driver() + "。请尽快上车。";
            case IN_PROGRESS -> "正在去目的地的路上。" + distance(p, "离目的地");
            default -> "正在为你找司机，有司机接单会马上告诉你。等待中随时可以取消，不收费。";
        };
    }

    public static String cancel(CancelQuote q, long freeMinutes) {
        String fee = cancelFee(q, freeMinutes);
        return q.allowed() ? fee + "确定要取消吗？" : fee;
    }

    // 只报费用，不问要不要取消：乘客可能只是打听一下
    public static String cancelFee(CancelQuote q, long freeMinutes) {
        if (!q.allowed()) return "行程已经开始，不能取消了。想提前下车的话，请直接和司机说。";
        if (q.fee().signum() == 0) return "现在取消不收费。";
        String why = q.status() == OrderStatus.ARRIVED
                ? "司机已经到上车点了" : "司机接单已经超过 " + freeMinutes + " 分钟";
        return why + "，现在取消要收 " + q.fee().stripTrailingZeros().toPlainString() + " 元。";
    }

    private static String distance(TripProgress p, String prefix) {
        if (p.distanceMeters() == null) return "司机的位置暂时没有更新，过一会儿再问我。";
        String d = p.distanceMeters() < 1000 ? p.distanceMeters() + " 米"
                : String.format(Locale.ROOT, "%.1f 公里", p.distanceMeters() / 1000.0);
        return prefix + "约 " + d + "，大约 " + p.etaMinutes() + " 分钟到。";
    }
}