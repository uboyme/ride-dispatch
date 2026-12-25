package com.caojie.ridedispatch.assistant.trip;

import com.caojie.ridedispatch.config.RideDispatchProperties;
import com.caojie.ridedispatch.enums.OrderStatus;

import java.math.BigDecimal;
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

    // 取消卡上的话。卡上只说现在的价：乘客马上就要点按钮了
    public static String cancel(CancelQuote q, RideDispatchProperties p) {
        return q.allowed() ? currentFee(q, p) + "确定要取消吗？" : currentFee(q, p);
    }

    // 乘客只是打听。现在免费的话，还要说清楚什么时候开始收：只说"现在不收费"，每个字都对，
    // 乘客却可能放心地多等几分钟，结果多花一笔钱（对比实验里的真实问题）
    public static String cancelFee(CancelQuote q, RideDispatchProperties p) {
        String now = currentFee(q, p);
        boolean willCharge = q.allowed() && q.fee().signum() == 0 && q.status().hasFreeCancellationWindow();
        return !willCharge ? now : now + "接单满 " + p.freeCancellationMinutes() + " 分钟，或者司机到了以后再取消，要收 "
                + yuan(p.cancellationFee()) + " 元。";
    }

    private static String currentFee(CancelQuote q, RideDispatchProperties p) {
        if (!q.allowed()) return "行程已经开始，不能取消了。想提前下车的话，请直接和司机说。";
        if (q.fee().signum() == 0) return "现在取消不收费。";
        String why = q.status() == OrderStatus.ARRIVED
                ? "司机已经到上车点了" : "司机接单已经超过 " + p.freeCancellationMinutes() + " 分钟";
        return why + "，现在取消要收 " + yuan(q.fee()) + " 元。";
    }

    // 5.00 → "5"
    private static String yuan(BigDecimal fee) {
        return fee.stripTrailingZeros().toPlainString();
    }

    private static String distance(TripProgress p, String prefix) {
        if (p.distanceMeters() == null) return "司机的位置暂时没有更新，过一会儿再问我。";
        String d = p.distanceMeters() < 1000 ? p.distanceMeters() + " 米"
                : String.format(Locale.ROOT, "%.1f 公里", p.distanceMeters() / 1000.0);
        return prefix + "约 " + d + "，大约 " + p.etaMinutes() + " 分钟到。";
    }
}