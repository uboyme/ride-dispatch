package com.caojie.ridedispatch.push;

import com.caojie.ridedispatch.auth.CurrentUser;
import com.caojie.ridedispatch.auth.Role;
import com.caojie.ridedispatch.auth.TokenStore;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;
import org.springframework.web.util.UriComponentsBuilder;

import java.util.Map;
import java.util.Optional;

// 司机连 WebSocket 时先验证 token：ws://主机/ws/driver?token=xxx。
// 浏览器的 WebSocket 握手不能自定义请求头，所以 token 只能放在地址参数里。
// 验证通过就把司机 id 放进连接属性，DriverWebSocketHandler 从那里取，不再相信地址里传的 driverId
@Component
@RequiredArgsConstructor
public class DriverHandshakeInterceptor implements HandshakeInterceptor {

    public static final String DRIVER_ID = "driverId";

    private final TokenStore tokenStore;

    @Override
    public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                   WebSocketHandler handler, Map<String, Object> attributes) {
        String token = UriComponentsBuilder.fromUri(request.getURI()).build().getQueryParams().getFirst("token");
        Optional<CurrentUser> user = tokenStore.find(token).filter(u -> u.role() == Role.DRIVER);
        if (user.isEmpty()) {
            response.setStatusCode(HttpStatus.UNAUTHORIZED);   // 握手直接失败，连接建立不起来
            return false;
        }
        attributes.put(DRIVER_ID, user.get().id());
        return true;
    }

    @Override
    public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response,
                               WebSocketHandler handler, Exception exception) {
    }
}
