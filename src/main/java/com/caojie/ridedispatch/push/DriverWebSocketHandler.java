package com.caojie.ridedispatch.push;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.json.JsonMapper;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

// 司机连接：ws://主机:8080/ws/driver?driverId=1
@Slf4j
@Component
@RequiredArgsConstructor
public class DriverWebSocketHandler extends TextWebSocketHandler {
    // driverId → 连接。每个司机只保留最新的一条
    private final Map<Long, WebSocketSession> sessions = new ConcurrentHashMap<>();
    private final JsonMapper jsonMapper;

    @Override
    public void afterConnectionEstablished(WebSocketSession session) throws Exception {
        Long driverId = parseDriverId(session);
        if (driverId == null) {
            session.close(CloseStatus.BAD_DATA);
            return;
        }
        session.getAttributes().put("driverId", driverId);
        // 原生连接不允许多个线程同时发送（比如派单和超时同时推给同一个司机）。
        // 包一层之后：同一时刻只有一个线程在发，发得慢就先放进缓冲区；超过 5 秒或缓冲超过 64KB 就断开这个连接
        WebSocketSession safe = new ConcurrentWebSocketSessionDecorator(session, 5000, 64 * 1024);
        WebSocketSession old = sessions.put(driverId, safe);
        // 同一个司机又连了一次（比如断网重连），关掉旧连接
        if (old != null && old.isOpen()) old.close(CloseStatus.NORMAL);
        log.debug("司机 {} 已连接，当前在线连接 {}", driverId, sessions.size());
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        Long driverId = (Long) session.getAttributes().get("driverId");
        if (driverId == null) return;
        // 只有 Map 里存的还是这条连接时才删：旧连接比新连接晚断开时，不能把新连接误删了
        sessions.computeIfPresent(driverId, (id, s) -> s.getId().equals(session.getId()) ? null : s);
    }

    // 推送给某个司机；司机不在线或发送失败返回 false
    public boolean send(Long driverId, Object payload) {
        WebSocketSession session = sessions.get(driverId);
        if (session == null || !session.isOpen()) return false;
        try {
            session.sendMessage(new TextMessage(jsonMapper.writeValueAsString(payload)));
            return true;
        } catch (Exception e) {
            log.warn("推送失败 driverId={}", driverId, e);
            return false;
        }
    }

    private Long parseDriverId(WebSocketSession session) {
        if (session.getUri() == null) return null;
        String value = UriComponentsBuilder.fromUri(session.getUri()).build().getQueryParams().getFirst("driverId");
        try {
            return value == null ? null : Long.valueOf(value);
        } catch (NumberFormatException e) {
            return null;
        }
    }
}