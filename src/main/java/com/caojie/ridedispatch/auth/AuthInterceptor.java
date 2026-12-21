package com.caojie.ridedispatch.auth;

import com.caojie.ridedispatch.common.BizException;
import com.caojie.ridedispatch.common.ErrorCode;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

import java.util.Arrays;

//HandlerInterceptor 是 Spring MVC 提供的接口。
//实现它，就可以在 Controller 方法执行之前或之后插入自己的逻辑。
@Slf4j
@Component
@RequiredArgsConstructor
public class AuthInterceptor implements HandlerInterceptor {

    public static final String TOKEN_ATTR = AuthInterceptor.class.getName() + ".token";
    private static final String BASE_PACKAGE = "com.caojie.ridedispatch";
    private static final String BEARER = "Bearer ";

    private final TokenStore tokenStore;

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        // 流式对话（SSE）结束时，Spring 会对同一个请求再分发一次（ASYNC），拦截器会再被调用。
        // 第一次已经校验过、用户也放进了请求属性，这里直接放行：不重复查 Redis，
        // 也避免对话进行中 token 恰好被作废时，在响应已经发出去之后才抛 401
        if (request.getDispatcherType() == DispatcherType.ASYNC) return true;

        // 只管我们自己写的接口；Swagger、Actuator、Spring 自带的 /error 不归这里管
        if (!(handler instanceof HandlerMethod hm)
                || !hm.getBeanType().getPackageName().startsWith(BASE_PACKAGE)) {
            return true;
        }

        // 方法上的声明优先；方法上什么都没写，再看类上的
        RequireRole required = hm.getMethodAnnotation(RequireRole.class);
        boolean isPublic = hm.hasMethodAnnotation(PublicApi.class);
        if (required == null && !isPublic) {
            required = AnnotatedElementUtils.findMergedAnnotation(hm.getBeanType(), RequireRole.class);
            isPublic = AnnotatedElementUtils.hasAnnotation(hm.getBeanType(), PublicApi.class);
        }

        if (isPublic) return true;
        if (required == null) {
            // 既没声明角色也没声明公开：拒绝，并打错误日志提醒补上
            log.error("接口没有声明访问权限，已拒绝：{}", hm);
            throw new BizException(ErrorCode.FORBIDDEN);
        }

        String token = bearerToken(request);
        CurrentUser user = tokenStore.find(token)
                .orElseThrow(() -> new BizException(ErrorCode.UNAUTHORIZED));
        if (!Arrays.asList(required.value()).contains(user.role())) {
            throw new BizException(ErrorCode.FORBIDDEN);
        }

        request.setAttribute(CurrentUser.ATTR, user);
        request.setAttribute(TOKEN_ATTR, token);   // 退出登录时要用
        return true;
    }

    // 请求头 Authorization: Bearer <token>
    private static String bearerToken(HttpServletRequest request) {
        String header = request.getHeader("Authorization");
        return header != null && header.startsWith(BEARER) ? header.substring(BEARER.length()).trim() : null;
    }
}
