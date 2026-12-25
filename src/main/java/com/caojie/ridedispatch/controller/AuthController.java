package com.caojie.ridedispatch.controller;

import com.caojie.ridedispatch.auth.*;
import com.caojie.ridedispatch.common.BizException;
import com.caojie.ridedispatch.common.ErrorCode;
import com.caojie.ridedispatch.common.RateLimiter;
import com.caojie.ridedispatch.common.Result;
import com.caojie.ridedispatch.config.RideDispatchProperties;
import com.caojie.ridedispatch.dto.AdminLoginRequest;
import com.caojie.ridedispatch.dto.LoginResponse;
import com.caojie.ridedispatch.entity.Passenger;
import com.caojie.ridedispatch.mapper.PassengerMapper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;

@Tag(name = "登录", description = "演示用：乘客游客登录、管理员密码登录")
@RestController
@RequestMapping("/auth")
@RequiredArgsConstructor
public class AuthController {


    private final TokenStore tokenStore;
    private final PassengerMapper passengerMapper;
    private final AuthProperties props;
    private final RateLimiter rateLimiter;
    private final RideDispatchProperties appProps;

    @Operation(summary = "游客登录（乘客）", description = "服务端分配一个新的乘客 id 并发 token。不能指定 id，所以没法冒充别人")
    @PublicApi
    @PostMapping("/guest")
    public Result<LoginResponse> guest(HttpServletRequest request) {
        // 按 IP 限：游客登录是公开的，不限的话一个人能无限换乘客身份，绕过按乘客算的助手限流
        var limit = appProps.rateLimit();
        rateLimiter.check("guest:" + request.getRemoteAddr(), limit.guestLoginCapacity(), limit.guestLoginPerSecond());
        // id 由 MySQL 自增主键分配，不能用 Redis 计数器：Redis 没开持久化，一重启就从头数，
        // 新游客会拿到别人用过的 id，看到那个人的订单
        Passenger p = new Passenger();
        p.setCreatedAt(LocalDateTime.now());
        passengerMapper.insert(p);   // 插入后 MyBatis-Plus 会把自增的 id 填回 p
        return Result.ok(login(new CurrentUser(Role.PASSENGER, p.getId())));
    }

    @Operation(summary = "管理员登录", description = "密码来自环境变量 ADMIN_PASSWORD；没配置时不开放")
    @PublicApi
    @PostMapping("/admin")
    public Result<LoginResponse> admin(@Valid @RequestBody AdminLoginRequest req, HttpServletRequest request) {
        // 必须在比对密码之前限：放在后面的话，猜错的请求照样能无限发，等于没防暴力破解
        var limit = appProps.rateLimit();
        rateLimiter.check("admin-login:" + request.getRemoteAddr(),
                limit.adminLoginCapacity(), limit.adminLoginPerSecond());

        String expected = props.adminPassword();
        // MessageDigest.isEqual 逐字节比完才返回，耗时和"第几位开始不一样"无关；
        // 用 equals 的话，猜对的前缀越长比得越久，攻击者能靠测时间一位一位猜出密码（时序攻击）
        if (expected == null || expected.isBlank()
                || !MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                req.password().getBytes(StandardCharsets.UTF_8))) {
            throw new BizException(ErrorCode.UNAUTHORIZED, "密码错误");
        }
        return Result.ok(login(new CurrentUser(Role.ADMIN, 0)));
    }

    @Operation(summary = "我是谁", description = "看当前 token 对应的角色和 id")
    @RequireRole({Role.PASSENGER, Role.DRIVER, Role.ADMIN})
    @GetMapping("/me")
    public Result<CurrentUser> me(CurrentUser user) {
        return Result.ok(user);
    }

    @Operation(summary = "退出登录", description = "当前 token 立即失效")
    @RequireRole({Role.PASSENGER, Role.DRIVER, Role.ADMIN})
    @PostMapping("/logout")
    public Result<Void> logout(HttpServletRequest request) {
        tokenStore.revoke((String) request.getAttribute(AuthInterceptor.TOKEN_ATTR));
        return Result.ok();
    }

    private LoginResponse login(CurrentUser user) {
        return new LoginResponse(tokenStore.issue(user), user.role(), user.id());
    }
}
