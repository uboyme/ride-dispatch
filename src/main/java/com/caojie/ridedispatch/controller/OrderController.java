package com.caojie.ridedispatch.controller;

import com.caojie.ridedispatch.auth.CurrentUser;
import com.caojie.ridedispatch.auth.PublicApi;
import com.caojie.ridedispatch.auth.RequireRole;
import com.caojie.ridedispatch.auth.Role;
import com.caojie.ridedispatch.common.Result;
import com.caojie.ridedispatch.dto.CreateOrderRequest;
import com.caojie.ridedispatch.entity.RideOrder;
import com.caojie.ridedispatch.service.OrderService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

// 乘客接口（下单、查看、取消）从 token 取身份；司机接口 D5 ② 再改
@Tag(name = "订单", description = "下单、接单、行程推进、取消")
@RestController
@RequestMapping("/orders")
@RequiredArgsConstructor
public class OrderController {
    private final OrderService orderService;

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

    @Operation(summary = "乘客取消订单", description = "待派单、已派单免费；接单 3 分钟后或司机到达后取消收 5 元；行程中不能取消")
    @RequireRole(Role.PASSENGER)
    @PostMapping("/{id}/cancel")
    public Result<RideOrder> cancel(CurrentUser user, @PathVariable Long id) {
        return Result.ok(orderService.cancel(id, user.id()));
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

}
