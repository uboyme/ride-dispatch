package com.caojie.ridedispatch.common;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;

// 按天计数的全站配额：Redis 里每天一个计数器，key 带日期，过两天自动删除
@Slf4j
@Component
@RequiredArgsConstructor
public class DailyQuota {

    // 按北京时间算"今天"：服务器容器的时区一般是 UTC，用默认时区的话每天早上 8 点才重置
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private final StringRedisTemplate redis;

    // 占用一次名额，返回占用后是否还在上限内。limit <= 0 表示不限制
    public boolean tryConsume(String name, long limit) {
        if (limit <= 0) {
            return true;
        }
        String key = keyOf(name);
        try {
            Long count = redis.opsForValue().increment(key);
            if (count != null && count == 1) {
                // 当天第一次才设过期；留两天余量，跨零点前后的请求不会因为 key 提前消失被重新计数
                redis.expire(key, Duration.ofDays(2));
            }
            return count == null || count <= limit;
        } catch (RuntimeException e) {
            // 和限流器一样放行：Redis 短暂故障时，宁可多花一点钱，也不要让助手整个不可用
            log.warn("每日配额计数失败，放行：{}", e.toString());
            return true;
        }
    }

    // 只看不占：给状态接口用，页面打开时就知道今天的名额用完了没有
    public boolean exhausted(String name, long limit) {
        if (limit <= 0) {
            return false;
        }
        try {
            String count = redis.opsForValue().get(keyOf(name));
            return count != null && Long.parseLong(count) >= limit;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static String keyOf(String name) {
        return "quota:" + name + ":" + LocalDate.now(ZONE);
    }
}