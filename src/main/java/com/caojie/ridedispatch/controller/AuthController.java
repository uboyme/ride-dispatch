package com.caojie.ridedispatch.controller;

import com.caojie.ridedispatch.auth.*;
import com.caojie.ridedispatch.common.BizException;
import com.caojie.ridedispatch.common.ErrorCode;
import com.caojie.ridedispatch.common.Result;
import com.caojie.ridedispatch.dto.AdminLoginRequest;
import com.caojie.ridedispatch.dto.LoginResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

@Tag(name = "登录", description = "演示用：乘客游客登录、管理员密码登录")
@RestController
@RequestMapping("/auth")
@RequiredArgsConstructor
public class AuthController {

    private static final String PASSENGER_SEQ = "passenger:id:seq";
    // 游客 id 从 200 万开始，避开测试和压测里手写的乘客 id（1001、999xxx 这些）
    private static final long GUEST_ID_BASE = 2_000_000L;

    private final TokenStore tokenStore;
    private final StringRedisTemplate redis;
    private final AuthProperties props;

    @Operation(summary = "游客登录（乘客）", description = "服务端分配一个新的乘客 id 并发 token。不能指定 id，所以没法冒充别人")
    @PublicApi
    @PostMapping("/guest")
    public Result<LoginResponse> guest() {
        long id = GUEST_ID_BASE + redis.opsForValue().increment(PASSENGER_SEQ);
        return Result.ok(login(new CurrentUser(Role.PASSENGER, id)));
    }

    @Operation(summary = "管理员登录", description = "密码来自环境变量 ADMIN_PASSWORD；没配置时不开放")
    @PublicApi
    @PostMapping("/admin")
    public Result<LoginResponse> admin(@Valid @RequestBody AdminLoginRequest req) {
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
