package com.caojie.ridedispatch.common;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.util.List;

// 令牌桶限流（Redis + Lua，原子执行）。key 由调用方决定按什么限：乘客 id、IP……
@Slf4j
@Component
@RequiredArgsConstructor
public class RateLimiter {

    private static final DefaultRedisScript<Long> TOKEN_BUCKET = new DefaultRedisScript<>();
    static {
        TOKEN_BUCKET.setLocation(new ClassPathResource("lua/token_bucket.lua"));
        TOKEN_BUCKET.setResultType(Long.class);
    }

    private final StringRedisTemplate redis;

    // 放行返回 true。Redis 出错时也放行（打日志）：限流是保护措施，
    // 不能因为它自己出了问题，就让所有正常请求都失败
    public boolean tryAcquire(String key, int capacity, double perSecond) {
        try {
            Long allowed = redis.execute(TOKEN_BUCKET, List.of("ratelimit:" + key),
                    String.valueOf(capacity), String.valueOf(perSecond));
            return allowed != null && allowed == 1;
        } catch (Exception e) {
            log.warn("限流检查失败，本次放行 key={}", key, e);
            return true;
        }
    }

    // 拿不到令牌就抛 429
    public void check(String key, int capacity, double perSecond) {
        if (!tryAcquire(key, capacity, perSecond)) {
            throw new BizException(ErrorCode.TOO_MANY_REQUESTS);
        }
    }
}