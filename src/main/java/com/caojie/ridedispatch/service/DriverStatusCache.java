package com.caojie.ridedispatch.service;

import com.caojie.ridedispatch.enums.DriverStatus;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.time.Duration;

/**
 * 司机状态缓存（Cache Aside）：读时没有就查 MySQL 再写入；状态一变，事务提交后删除。
 * 只用来判断"要不要把司机放进派单 GEO"，派单仍由 MySQL 条件更新裁决，所以短暂不一致不会派错单。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DriverStatusCache {
    // 过期兜底：删除失败或者读线程回填了旧值，最多错 30 秒
    private static final Duration TTL = Duration.ofSeconds(30);

    private final StringRedisTemplate redis;

    private static String key(Long driverId) {
        return "driver:status:" + driverId;
    }

    // 没有缓存时返回 null
    public DriverStatus get(Long driverId) {
        String value = redis.opsForValue().get(key(driverId));
        return value == null ? null : DriverStatus.valueOf(value);
    }

    public void put(Long driverId, DriverStatus status) {
        redis.opsForValue().set(key(driverId), status.name(), TTL);
    }

    // 提交后再删：提交前删的话，别的线程可能把还没提交的旧状态读回缓存
    // fallbackExecution = true：上线、下线没有事务，没有它这个监听者就不会执行
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onStatusChanged(DriverStatusChangedEvent event) {
        try {
            redis.delete(key(event.driverId()));
        } catch (Exception e) {
            // 删除失败不影响业务，靠 TTL 兜底
            log.warn("删除司机状态缓存失败 driverId={}", event.driverId(), e);
        }
    }
}
