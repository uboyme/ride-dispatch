package com.caojie.ridedispatch.auth;

import com.caojie.ridedispatch.common.BizException;
import com.caojie.ridedispatch.common.ErrorCode;
import org.springframework.core.MethodParameter;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

// Controller 方法参数里写了 CurrentUser，就把拦截器查好的当前用户填进去。
// 和 @RequestBody 把 JSON 变成对象是同一套机制
public class CurrentUserArgumentResolver implements HandlerMethodArgumentResolver {

    @Override
    public boolean supportsParameter(MethodParameter parameter) {
        return parameter.getParameterType() == CurrentUser.class;
    }

    @Override
    public Object resolveArgument(MethodParameter parameter, ModelAndViewContainer mavContainer,
                                  NativeWebRequest webRequest, WebDataBinderFactory binderFactory) {
        Object user = webRequest.getAttribute(CurrentUser.ATTR, RequestAttributes.SCOPE_REQUEST);
        // 接口要 CurrentUser 却声明成了 @PublicApi，拦截器没查用户：按没登录处理
        if (user == null) throw new BizException(ErrorCode.UNAUTHORIZED);
        return user;
    }
}
