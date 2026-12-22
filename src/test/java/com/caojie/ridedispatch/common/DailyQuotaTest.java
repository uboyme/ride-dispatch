package com.caojie.ridedispatch.common;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class DailyQuotaTest {

    @Autowired
    DailyQuota quota;

    @Autowired
    StringRedisTemplate redis;

    // 每个用例用自己的名字，测完删掉，不污染本地 Redis，也不和上次运行的计数混在一起
    private final List<String> keys = new ArrayList<>();

    private String newName() {
        String name = "test-" + UUID.randomUUID();
        keys.add(keyOf(name));
        return name;
    }

    // 和 DailyQuota 里的拼法一致：按北京时间的日期
    private static String keyOf(String name) {
        return "quota:" + name + ":" + LocalDate.now(ZoneId.of("Asia/Shanghai"));
    }

    @AfterEach
    void cleanup() {
        redis.delete(keys);
    }

    @Test
    void 数到上限为止_超过后拒绝() {
        String name = newName();
        assertThat(quota.tryConsume(name, 3)).isTrue();
        assertThat(quota.tryConsume(name, 3)).isTrue();
        assertThat(quota.tryConsume(name, 3)).as("第 3 次正好等于上限，放行").isTrue();
        assertThat(quota.tryConsume(name, 3)).as("第 4 次超过上限").isFalse();
        assertThat(quota.tryConsume(name, 3)).as("超过之后一直拒绝").isFalse();
    }

    @Test
    void 上限为0时不限制_也不往Redis里写() {
        String name = newName();
        for (int i = 0; i < 10; i++) {
            assertThat(quota.tryConsume(name, 0)).isTrue();
        }
        assertThat(redis.hasKey(keyOf(name))).as("不限制时不计数").isFalse();
    }

    @Test
    void key按北京时间的日期命名_并且设了约两天的过期() {
        String name = newName();
        quota.tryConsume(name, 3);

        assertThat(redis.hasKey(keyOf(name))).as("key 里的日期是北京时间的今天").isTrue();
        // 没设过期的话 getExpire 返回 -1，每天的 key 会永远留在 Redis 里
        Long ttl = redis.getExpire(keyOf(name), TimeUnit.SECONDS);
        assertThat(ttl).isBetween(Duration.ofDays(2).toSeconds() - 60, Duration.ofDays(2).toSeconds());
    }

    @Test
    void 并发占名额时_放行的次数正好等于上限() throws Exception {
        String name = newName();
        int threads = 20;
        int limit = 5;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger passed = new AtomicInteger();

        for (int i = 0; i < threads; i++) {
            pool.submit(() -> {
                start.await();   // 所有线程都就位后一起开跑，尽量撞在同一时刻
                if (quota.tryConsume(name, limit)) {
                    passed.incrementAndGet();
                }
                return null;
            });
        }
        start.countDown();
        pool.shutdown();
        assertThat(pool.awaitTermination(10, TimeUnit.SECONDS)).isTrue();

        // INCR 是 Redis 里的原子操作，每个请求拿到的计数都不一样，所以不会多放。
        // 如果写成"先 GET 再判断再 SET"，几个线程可能同时读到 4，一起放行
        assertThat(passed.get()).isEqualTo(limit);
    }

    @Test
    void Redis出错时放行() {
        StringRedisTemplate broken = mock(StringRedisTemplate.class);
        when(broken.opsForValue()).thenThrow(new RedisConnectionFailureException("模拟 Redis 连不上"));
        DailyQuota quotaWithBrokenRedis = new DailyQuota(broken);

        assertThat(quotaWithBrokenRedis.tryConsume("any", 3))
                .as("计数失败时宁可多花一点钱，也不让助手整个不可用")
                .isTrue();
    }
}