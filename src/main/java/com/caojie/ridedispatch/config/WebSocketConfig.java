package com.caojie.ridedispatch.config;

import com.caojie.ridedispatch.push.DriverHandshakeInterceptor;
import com.caojie.ridedispatch.push.DriverWebSocketHandler;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.tomcat.TomcatConnectorCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.server.standard.ServletServerContainerFactoryBean;

@Configuration
@EnableWebSocket
@RequiredArgsConstructor
public class WebSocketConfig implements WebSocketConfigurer {
    private final DriverWebSocketHandler driverHandler;
    private final DriverHandshakeInterceptor driverHandshakeInterceptor;

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(driverHandler, "/ws/driver").addInterceptors(driverHandshakeInterceptor);
    }

    // Tomcat 默认给每条连接预分配两块 8192 的接收缓冲区（文本 16KB + 二进制 8KB），连接空闲时也一直占着。
    // 司机几乎不往服务端发消息，调到 1KB；超过 1KB 的消息会被拒绝，连接关闭
    @Bean
    public ServletServerContainerFactoryBean webSocketContainer() {
        ServletServerContainerFactoryBean container = new ServletServerContainerFactoryBean();
        container.setMaxTextMessageBufferSize(1024);
        container.setMaxBinaryMessageBufferSize(1024);
        return container;
    }

    // Tomcat 给每条 TCP 连接（HTTP 和 WebSocket 都算）配一块 8KB 读缓冲、一块 8KB 写缓冲，连接空闲时也占着。
    // 我们的请求和推送都只有几百字节，调到 2KB
    @Bean
    public TomcatConnectorCustomizer smallSocketBuffers() {
        return connector -> {
            connector.setProperty("socket.appReadBufSize", "2048");
            connector.setProperty("socket.appWriteBufSize", "2048");
        };
    }
}