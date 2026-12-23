package com.caojie.ridedispatch.push;

import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;

// 乘客的 SSE 连接：一个乘客可能同时开着手机和电脑，所以每人一组连接。
// 只存在本机内存里：部署多个实例时，乘客连在 A、事件发生在 B 就推不到，
// 那时要用 Redis 发布订阅把事件广播给所有实例（和司机的 WebSocket 是同一个问题）
@Slf4j
@Component
public class PassengerPushHub {

    // 连接保持 30 分钟，到时间断开，前端自己重连。让长时间不看的页面把连接释放掉
    private static final long TIMEOUT_MS = Duration.ofMinutes(30).toMillis();
    // 每个乘客最多同时 3 个连接，超过就关掉最早的：防止一个人开几千个连接把内存占满
    static final int MAX_PER_PASSENGER = 3;

    private final Map<Long, Deque<SseEmitter>> emitters = new ConcurrentHashMap<>();

    public SseEmitter subscribe(long passengerId) {
        SseEmitter emitter = new SseEmitter(TIMEOUT_MS);
        register(passengerId, emitter);
        return emitter;
    }

    // 包级可见：测试直接注册假的连接
    void register(long passengerId, SseEmitter emitter) {
        emitter.onCompletion(() -> remove(passengerId, emitter));
        emitter.onTimeout(() -> remove(passengerId, emitter));
        emitter.onError(e -> remove(passengerId, emitter));
        List<SseEmitter> evicted = new ArrayList<>();
        // 对同一个乘客的增删都放在 compute 里，ConcurrentHashMap 保证按 key 原子执行：
        // 不会出现"刚判断列表空了要删掉，另一个线程正往里加"的情况
        emitters.compute(passengerId, (id, list) -> {
            Deque<SseEmitter> l = list == null ? new ConcurrentLinkedDeque<>() : list;
            l.addLast(emitter);
            while (l.size() > MAX_PER_PASSENGER) {
                evicted.add(l.pollFirst());
            }
            return l;
        });
        // 在 compute 外面关：complete 可能触发回调，回调里又会改这个 Map
        evicted.forEach(SseEmitter::complete);
    }

    // 乘客不在线就不发：不缓存，他重新打开页面时查一次订单状态就知道了
    public void send(long passengerId, PassengerPush push) {
        Deque<SseEmitter> list = emitters.get(passengerId);
        if (list == null) return;
        for (SseEmitter emitter : list) {
            try {
                emitter.send(SseEmitter.event().name("trip").data(push, MediaType.APPLICATION_JSON));
            } catch (IOException | IllegalStateException e) {
                // 对方已经断开（关了页面、网络断了）：移除，不影响他其他设备上的连接
                remove(passengerId, emitter);
            }
        }
    }

    // 每 20 秒发一个注释行：Nginx 默认 60 秒没数据就断开代理连接；顺便清理已经断开的连接
    @Scheduled(fixedRate = 20_000)
    public void heartbeat() {
        emitters.forEach((passengerId, list) -> list.forEach(emitter -> {
            try {
                emitter.send(SseEmitter.event().comment("ping"));
            } catch (IOException | IllegalStateException e) {
                remove(passengerId, emitter);
            }
        }));
    }

    int connectionCount() {
        return emitters.values().stream().mapToInt(Deque::size).sum();
    }

    private void remove(long passengerId, SseEmitter emitter) {
        emitters.computeIfPresent(passengerId, (id, list) -> {
            list.remove(emitter);
            return list.isEmpty() ? null : list;   // 返回 null，这个乘客的记录就从 Map 里删掉
        });
    }
}