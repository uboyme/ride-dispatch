package com.caojie.ridedispatch.common;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class RateLimiterTest {

    @Autowired private RateLimiter limiter;
    @Autowired private StringRedisTemplate redis;

    private final String key = "test:" + UUID.randomUUID();

    @Test
    void burstThenRefill() throws InterruptedException {
        // 容量 3，每秒补 2 个
        assertThat(limiter.tryAcquire(key, 3, 2)).isTrue();
        assertThat(limiter.tryAcquire(key, 3, 2)).isTrue();
        assertThat(limiter.tryAcquire(key, 3, 2)).isTrue();
        assertThat(limiter.tryAcquire(key, 3, 2)).isFalse();   // 桶空了

        Thread.sleep(600);                                       // 0.6 秒补了 1.2 个
        assertThat(limiter.tryAcquire(key, 3, 2)).isTrue();
        assertThat(limiter.tryAcquire(key, 3, 2)).isFalse();   // 只补够了 1 个
    }

    @Test
    void concurrentRequestsNeverExceedCapacity() throws Exception {
        // 20 个线程同时抢容量为 5 的桶（补充速度极慢，测试期间可以忽略）：必须正好放行 5 个
        int threads = 20;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Boolean>> results = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            results.add(pool.submit(() -> {
                start.await();
                return limiter.tryAcquire(key, 5, 0.001);
            }));
        }
        start.countDown();

        int allowed = 0;
        for (Future<Boolean> f : results) if (f.get()) allowed++;
        pool.shutdown();

        assertThat(allowed).isEqualTo(5);
    }

    @AfterEach
    void cleanUp() {
        redis.delete("ratelimit:" + key);
    }
}