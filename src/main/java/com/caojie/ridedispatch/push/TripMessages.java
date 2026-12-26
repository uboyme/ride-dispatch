package com.caojie.ridedispatch.push;

import com.caojie.ridedispatch.entity.Driver;
import com.caojie.ridedispatch.entity.RideOrder;
import com.caojie.ridedispatch.enums.CancelBy;
import com.caojie.ridedispatch.enums.OrderStatus;
import com.caojie.ridedispatch.service.LostDriverService;

import java.math.BigDecimal;

// 行程事件推给乘客的话。状态是确定的，用模板拼，不调模型：零成本、零延迟、不会说错
public final class TripMessages {

    private TripMessages() {}

    // 返回 null 表示这个状态不用告诉乘客
    public static String of(OrderStatus status, RideOrder order, Driver driver) {
        return switch (status) {
            case ACCEPTED -> "司机已接单：" + driverDesc(driver) + "。";
            case EN_ROUTE_TO_PICKUP -> "司机正在赶来接你，" + plate(driver) + "。";
            case ARRIVED -> "司机已到达上车点，请尽快上车，" + plate(driver) + "。";
            case IN_PROGRESS -> "已上车，行程开始，祝你一路顺利。";
            case COMPLETED -> "行程已结束，感谢乘坐。";
            case CANCELLED -> cancelled(order);
            // 待派单、已派单：乘客不用知道派给了谁、被拒了几次，接单时再通知
            default -> null;
        };
    }

    public static String driverDesc(Driver d) {
        if (d == null) return "车辆信息可以在订单里查看";
        return driverName(d) + "，" + nz(d.getCarColor()) + nz(d.getCarModel()) + "，车牌 " + nz(d.getCarPlate());
    }

    // 只给姓氏，不把司机的全名告诉乘客
    public static String driverName(Driver d) {
        return d.getName() == null || d.getName().isBlank() ? "司机" : d.getName().charAt(0) + "师傅";
    }

    private static String plate(Driver d) {
        return d == null || d.getCarPlate() == null ? "车牌可以在订单里查看" : "车牌 " + d.getCarPlate();
    }

    private static String cancelled(RideOrder o) {
        if (o.getCancelBy() == CancelBy.SYSTEM) {
            return LostDriverService.LOST_REASON.equals(o.getCancelReason())
                    ? "司机暂时联系不上，订单已取消，没有收取任何费用，你可以重新叫车。"
                    : "长时间没有司机接单，订单已自动取消，没有收取任何费用。";
        }
        BigDecimal fee = o.getCancelFee();
        return fee != null && fee.signum() > 0
                ? "订单已取消，收取取消费 " + fee.stripTrailingZeros().toPlainString() + " 元。"
                : "订单已取消，没有收取任何费用。";
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }
}