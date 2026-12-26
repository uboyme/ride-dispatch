package com.caojie.ridedispatch.controller;

import com.caojie.ridedispatch.assistant.trip.TripRoute;
import com.caojie.ridedispatch.assistant.trip.TripRouteService;
import com.caojie.ridedispatch.auth.*;
import com.caojie.ridedispatch.common.BizException;
import com.caojie.ridedispatch.common.ErrorCode;
import com.caojie.ridedispatch.common.Result;
import com.caojie.ridedispatch.dto.CreateDriverRequest;
import com.caojie.ridedispatch.dto.DriverRegisterResponse;
import com.caojie.ridedispatch.dto.LocationRequest;
import com.caojie.ridedispatch.entity.Driver;
import com.caojie.ridedispatch.entity.RideOrder;
import com.caojie.ridedispatch.service.DriverService;
import com.caojie.ridedispatch.service.OrderService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

// 司机接口：只有司机能调，路径里的司机 id 必须是 token 里的那个（注册除外）
@RequireRole(Role.DRIVER)
@Tag(name = "司机", description = "司机注册、上下线、位置上报")
@RestController
@RequestMapping("/drivers")
@RequiredArgsConstructor
public class DriverController {
    private final DriverService driverService;
    private final OrderService orderService;
    private final TokenStore tokenStore;
    private final TripRouteService tripRouteService;

    // 注册时还没有 token，所以单独标成公开：方法上的声明优先于类上的
    @Operation(summary = "司机注册", description = "新司机默认离线，需要调用上线接口才能接单。注册即登录：返回司机信息和 token")
    @PublicApi
    @PostMapping
    public Result<DriverRegisterResponse> create(@Valid @RequestBody CreateDriverRequest req) {
        Driver driver = driverService.create(req);
        String token = tokenStore.issue(new CurrentUser(Role.DRIVER, driver.getId()));
        return Result.ok(new DriverRegisterResponse(driver, token));
    }

    @Operation(summary = "查询司机", description = "只能查自己")
    @GetMapping("/{id}")
    public Result<Driver> get(CurrentUser user, @PathVariable Long id) {
        requireSelf(user, id);
        return Result.ok(driverService.get(id));
    }

    @Operation(summary = "司机上线", description = "离线 → 空闲，并加入附近司机的搜索范围")
    @PostMapping("/{id}/online")
    public Result<Void> online(CurrentUser user, @PathVariable Long id, @Valid @RequestBody LocationRequest req) {
        requireSelf(user, id);
        driverService.online(id, req.lng(), req.lat());
        return Result.ok();
    }

    @Operation(summary = "上报位置", description = "建议每 3 秒调用一次；只有空闲司机的位置会被写入")
    @PostMapping("/{id}/location")
    public Result<Void> location(CurrentUser user, @PathVariable Long id, @Valid @RequestBody LocationRequest req) {
        requireSelf(user, id);
        driverService.reportLocation(id, req.lng(), req.lat());
        return Result.ok();
    }

    @Operation(summary = "司机下线", description = "只有空闲状态才能下线")
    @PostMapping("/{id}/offline")
    public Result<Void> offline(CurrentUser user, @PathVariable Long id) {
        requireSelf(user, id);
        driverService.offline(id);
        return Result.ok();
    }

    @Operation(summary = "查询司机当前订单", description = "司机端轮询调用；没有进行中的订单时 data 为 null")
    @GetMapping("/{id}/current-order")
    public Result<RideOrder> currentOrder(CurrentUser user, @Parameter(description = "司机 ID", example = "1") @PathVariable Long id) {
        requireSelf(user, id);
        return Result.ok(orderService.currentOrderOfDriver(id));
    }

    @Operation(summary = "查询司机当前路线", description = "和乘客地图上是同一条；乘客那边还没查过时 data 为 null")
    @GetMapping("/{id}/current-route")
    public Result<TripRoute> currentRoute(CurrentUser user, @Parameter(description = "司机 ID", example = "1") @PathVariable Long id) {
        requireSelf(user, id);
        return Result.ok(tripRouteService.forDriver(id).orElse(null));
    }

    // 路径里的 id 是"我自称是谁"，必须和 token 里的司机一致，否则就是冒充别的司机。
    // 和查订单不同（那里的 id 是"要找的东西"，别人的当作不存在），这里直接拒绝
    private static void requireSelf(CurrentUser user, Long id) {
        if (user.id() != id) {
            throw new BizException(ErrorCode.FORBIDDEN, "只能操作自己的司机账号");
        }
    }
}
