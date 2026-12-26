package com.caojie.ridedispatch.controller;

import com.caojie.ridedispatch.assistant.trip.CurrentTrip;
import com.caojie.ridedispatch.assistant.trip.TripQuery;
import com.caojie.ridedispatch.assistant.trip.TripRoute;
import com.caojie.ridedispatch.assistant.trip.TripRouteService;
import com.caojie.ridedispatch.assistant.trip.TripTrack;
import com.caojie.ridedispatch.auth.CurrentUser;
import com.caojie.ridedispatch.auth.RequireRole;
import com.caojie.ridedispatch.auth.Role;
import com.caojie.ridedispatch.common.Result;
import com.caojie.ridedispatch.dto.CreateOrderRequest;
import com.caojie.ridedispatch.entity.RideOrder;
import com.caojie.ridedispatch.push.PassengerPushHub;
import com.caojie.ridedispatch.service.OrderService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.math.BigDecimal;

// 乘客接口（下单、查看、取消）和司机接口（接单、拒单、行程推进）都从 token 取身份，请求里不再传 passengerId / driverId
@Tag(name = "订单", description = "下单、接单、行程推进、取消")
@RestController
@RequestMapping("/orders")
@RequiredArgsConstructor
public class OrderController {
    private final OrderService orderService;
    private final PassengerPushHub pushHub;
    private final TripQuery tripQuery;
    private final TripRouteService tripRouteService;

    @Operation(summary = "乘客下单", description = "创建订单并立即尝试派单；附近没有空闲司机时，订单停在待派单，由定时任务重试")
    @RequireRole(Role.PASSENGER)
    @PostMapping
    public Result<RideOrder> create(CurrentUser user, @Valid @RequestBody CreateOrderRequest req) {
        return Result.ok(orderService.create(user.id(), req));
    }

    @Operation(summary = "查看订单", description = "只能看自己的订单；别人的订单返回不存在")
    @RequireRole(Role.PASSENGER)
    @GetMapping("/{id}")
    public Result<RideOrder> get(CurrentUser user, @PathVariable Long id) {
        return Result.ok(orderService.getForPassenger(id, user.id()));
    }

    @Operation(summary = "我现在这一单", description = "页面刚打开、刷新或状态变化时查一次。没有进行中的订单时 data 为空")
    @RequireRole(Role.PASSENGER)
    @GetMapping("/current")
    public Result<CurrentTrip> current(CurrentUser user) {
        return Result.ok(tripQuery.current(user.id()).orElse(null));
    }

    // 地址里没有订单号，只看"我现在这一单"：传订单号就得多校验一次是不是本人的，漏了就能看到别人的行踪
    @Operation(summary = "我这一单的司机在哪", description = "地图每 3 秒查一次。没有进行中的订单时 data 为空；"
            + "司机还没接单，或位置超过 30 秒没更新时，lng 和 lat 为空")
    @RequireRole(Role.PASSENGER)
    @GetMapping("/current/track")
    public Result<TripTrack> track(CurrentUser user) {
        return Result.ok(tripQuery.track(user.id()).orElse(null));
    }

    @Operation(summary = "我这一单怎么走", description = "地图画线用，订单状态变化时查一次就行。接单后到司机到达前是司机来接的路线（PICKUP），"
            + "其他时候是起点到目的地（TRIP）；planned 为 false 表示高德没查到，只是一条直线")
    @RequireRole(Role.PASSENGER)
    @GetMapping("/current/route")
    public Result<TripRoute> route(CurrentUser user) {
        return Result.ok(tripRouteService.forPassenger(user.id()).orElse(null));
    }

    @Operation(summary = "乘客取消订单", description = "待派单、已派单免费；接单 3 分钟后或司机到达后取消收 5 元；行程中不能取消。"
            + "maxFee 传乘客看到的取消费，实际更高时不取消、返回 40906")
    @RequireRole(Role.PASSENGER)
    @PostMapping("/{id}/cancel")
    public Result<RideOrder> cancel(CurrentUser user, @PathVariable Long id,
                                    @RequestParam(required = false) BigDecimal maxFee) {
        return Result.ok(orderService.cancel(id, user.id(), maxFee));
    }

    @Operation(summary = "司机接单", description = "只有被派到这一单的司机才能接单；派单后 15 秒内不接单，订单会被改派")
    @RequireRole(Role.DRIVER)
    @PostMapping("/{id}/accept")
    public Result<Void> accept(CurrentUser user, @PathVariable Long id) {
        orderService.accept(id, user.id());
        return Result.ok();
    }

    @Operation(summary = "司机拒单", description = "订单退回待派单并重新派单，拒单的司机不会再收到这一单")
    @RequireRole(Role.DRIVER)
    @PostMapping("/{id}/reject")
    public Result<Void> reject(CurrentUser user, @PathVariable Long id) {
        orderService.reject(id, user.id());
        return Result.ok();
    }

    @Operation(summary = "出发去接乘客", description = "已接单 → 接驾中")
    @RequireRole(Role.DRIVER)
    @PostMapping("/{id}/depart")
    public Result<Void> depart(CurrentUser user, @PathVariable Long id) {
        orderService.depart(id, user.id());
        return Result.ok();
    }

    @Operation(summary = "到达上车点", description = "接驾中 → 司机已到达")
    @RequireRole(Role.DRIVER)
    @PostMapping("/{id}/arrive")
    public Result<Void> arrive(CurrentUser user, @PathVariable Long id) {
        orderService.arrive(id, user.id());
        return Result.ok();
    }

    @Operation(summary = "乘客上车", description = "司机已到达 → 行程中")
    @RequireRole(Role.DRIVER)
    @PostMapping("/{id}/pickup")
    public Result<Void> pickUp(CurrentUser user, @PathVariable Long id) {
        orderService.pickUp(id, user.id());
        return Result.ok();
    }

    @Operation(summary = "完成行程", description = "行程中 → 已完成，司机恢复空闲")
    @RequireRole(Role.DRIVER)
    @PostMapping("/{id}/complete")
    public Result<Void> complete(CurrentUser user, @PathVariable Long id) {
        orderService.complete(id, user.id());
        return Result.ok();
    }

    @Operation(summary = "订阅行程事件（SSE）",
            description = "接单、出发、到达、开始行程、结束、取消时推送。用 fetch 读流并带 Authorization 头；断线后重连，并查一次订单当前状态")
    @RequireRole(Role.PASSENGER)
    @GetMapping(value = "/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter events(CurrentUser user, HttpServletResponse response) {
        // 告诉 Nginx 不要缓冲这个响应，否则消息会攒在 Nginx 里，不会立刻到乘客手上
        response.setHeader("X-Accel-Buffering", "no");
        return pushHub.subscribe(user.id());
    }

}
