package com.caojie.ridedispatch.common;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;

@Getter
@RequiredArgsConstructor
public enum ErrorCode {
    SUCCESS(0, HttpStatus.OK, "success"),

    PARAM_INVALID(40000, HttpStatus.BAD_REQUEST, "参数错误"),
    UNAUTHORIZED(40100, HttpStatus.UNAUTHORIZED, "请先登录"),
    FORBIDDEN(40300, HttpStatus.FORBIDDEN, "没有权限"),
    ROUTE_NOT_FOUND(40400, HttpStatus.NOT_FOUND, "接口不存在"),
    DRIVER_NOT_FOUND(40401, HttpStatus.NOT_FOUND, "司机不存在"),
    ORDER_NOT_FOUND(40402, HttpStatus.NOT_FOUND, "订单不存在"),
    CARD_NOT_FOUND(40403, HttpStatus.NOT_FOUND, "确认卡不存在或已过期，请重新报价"),
    METHOD_NOT_ALLOWED(40500, HttpStatus.METHOD_NOT_ALLOWED, "不支持的请求方法"),
    DRIVER_STATUS_CONFLICT(40901, HttpStatus.CONFLICT, "司机当前状态不允许该操作"),
    ORDER_STATUS_CONFLICT(40902, HttpStatus.CONFLICT, "订单当前状态不允许该操作"),
    ORDER_CHANGED(40903, HttpStatus.CONFLICT, "订单状态已变化，请刷新后重试"),
    PHONE_ALREADY_REGISTERED(40904, HttpStatus.CONFLICT, "手机号已注册"),
    PASSENGER_HAS_ONGOING_ORDER(40905, HttpStatus.CONFLICT, "你还有进行中的订单"),
    CANCEL_FEE_CHANGED(40906, HttpStatus.CONFLICT, "取消费有变化，请重新确认"),
    UNSUPPORTED_MEDIA_TYPE(41500, HttpStatus.UNSUPPORTED_MEDIA_TYPE, "请求体必须是 JSON 格式"),
    LLM_BAD_OUTPUT(42201, HttpStatus.UNPROCESSABLE_ENTITY, "没听懂这句话，换个说法试试"),
    TOO_MANY_REQUESTS(42900, HttpStatus.TOO_MANY_REQUESTS, "操作太频繁，请稍后再试"),
    MAP_SERVICE_UNAVAILABLE(50301, HttpStatus.SERVICE_UNAVAILABLE, "地图服务暂时不可用"),
    ASSISTANT_BUSY(50302, HttpStatus.SERVICE_UNAVAILABLE, "叫车助手有点忙，请稍后再试"),
    LLM_UNAVAILABLE(50303, HttpStatus.SERVICE_UNAVAILABLE, "助手暂时没法理解你的话，请稍后再试，或者直接在下单页叫车"),
    DAILY_QUOTA_EXCEEDED(50304, HttpStatus.SERVICE_UNAVAILABLE, "今日体验名额已用完，可以直接在下单页叫车"),
    ASSISTANT_DISABLED(50305, HttpStatus.SERVICE_UNAVAILABLE, "叫车助手暂时关闭，可以直接在下单页叫车"),
    LLM_CIRCUIT_OPEN(50306, HttpStatus.SERVICE_UNAVAILABLE, "助手暂时没法理解你的话，请稍后再试，或者直接在下单页叫车"),

    SYSTEM_ERROR(50000, HttpStatus.INTERNAL_SERVER_ERROR, "系统繁忙，请稍后重试");

    private final int code;              // 业务错误码，返回给前端
    private final HttpStatus httpStatus; // HTTP 状态码
    private final String message;        // 默认提示
}
