package com.caojie.ridedispatch.job;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.caojie.ridedispatch.config.RideDispatchProperties;
import com.caojie.ridedispatch.entity.AssistantTrace;
import com.caojie.ridedispatch.entity.OrderReject;
import com.caojie.ridedispatch.entity.RideOrder;
import com.caojie.ridedispatch.enums.OrderStatus;
import com.caojie.ridedispatch.enums.ServiceType;
import com.caojie.ridedispatch.mapper.AssistantTraceMapper;
import com.caojie.ridedispatch.mapper.OrderRejectMapper;
import com.caojie.ridedispatch.mapper.RideOrderMapper;
import com.caojie.ridedispatch.service.DriverService;
import com.caojie.ridedispatch.service.LostDriverService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 维护任务：失联司机下线、清理已结束的旧订单。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MaintenanceJob {
    private static final int LOST_BATCH = 100;
    private static final int DELETE_BATCH = 1000;
    // 一次最多删 20 批（2 万行），剩下的下次再删：
    // 定时任务默认只有一个线程，删太久会挡住派单重试这些别的任务
    private static final int MAX_BATCHES_PER_RUN = 20;
    // 每批检查多少个：一次脚本执行 500 次 ZSCORE，耗时在毫秒以内，不会长时间占住 Redis
    private static final int RECONCILE_BATCH = 500;

    private final StringRedisTemplate redis;
    private final LostDriverService lostDriverService;
    private final RideOrderMapper orderMapper;
    private final OrderRejectMapper rejectMapper;
    private final AssistantTraceMapper traceMapper;
    private final RideDispatchProperties properties;

    /*
     * 对账：GEO 里有、心跳记录里没有的司机，从 GEO 移除。
     *   KEYS[1] = GEO key（底层是 ZSet），KEYS[2] = 心跳 ZSet
     *   ARGV    = 这一批司机 ID
     * 检查和移除放在同一个脚本里：Redis 执行脚本时不插入别的命令，
     * 不会出现"刚查完没心跳，司机就上线了，又被删掉"的情况
     */
    private static final RedisScript<Long> REMOVE_IF_NO_HEARTBEAT = RedisScript.of("""
        local removed = 0
        for _, id in ipairs(ARGV) do
          if not redis.call('ZSCORE', KEYS[2], id) then
            removed = removed + redis.call('ZREM', KEYS[1], id)
          end
        end
        return removed
        """, Long.class);

    // 心跳超时：找出最后上报时间早于"现在 - 超时"的司机，逐个处理
    @Scheduled(fixedDelayString = "${ride-dispatch.heartbeat-check-interval-ms:60000}")
    public void offlineLostDrivers() {
        long deadline = System.currentTimeMillis() - properties.heartbeatTimeoutSeconds() * 1000;
        Set<String> lost = redis.opsForZSet().rangeByScore(DriverService.HEARTBEAT_KEY, 0, deadline, 0, LOST_BATCH);
        if (lost == null) return;
        for (String id : lost) {
            try {
                lostDriverService.handle(Long.valueOf(id));
            } catch (Exception e) {
                log.error("处理失联司机 {} 失败", id, e);   // 一个出错不影响其他司机，下一轮还会再试
            }
        }
    }

    // 分批删除：每批先查 1000 个 id（走 (status, created_at) 索引），再按 id 删，每批都是一个很快提交的小事务
    @Scheduled(cron = "${ride-dispatch.order-cleanup-cron:0 17 * * * *}")
    public void cleanFinishedOrders() throws InterruptedException {
        if (properties.orderRetentionHours() <= 0) return;
        LocalDateTime before = LocalDateTime.now().minusHours(properties.orderRetentionHours());
        int total = 0;
        for (int batch = 0; batch < MAX_BATCHES_PER_RUN; batch++) {
            List<Long> ids = orderMapper.selectObjs(new LambdaQueryWrapper<RideOrder>()
                    .select(RideOrder::getId)
                    .in(RideOrder::getStatus, OrderStatus.COMPLETED, OrderStatus.CANCELLED)
                    .lt(RideOrder::getCreatedAt, before)
                    .last("LIMIT " + DELETE_BATCH));
            if (ids.isEmpty()) break;
            // 拒单记录只在订单进行中时有用，跟着订单一起删
            rejectMapper.delete(new LambdaQueryWrapper<OrderReject>().in(OrderReject::getOrderId, ids));
            orderMapper.deleteByIds(ids);
            total += ids.size();
            if (ids.size() < DELETE_BATCH) break;
            Thread.sleep(100);   // 批与批之间歇一下，把数据库让给正常请求
        }
        if (total > 0) log.info("清理已结束订单 {} 条（{} 小时以前）", total, properties.orderRetentionHours());
    }

    // 对账：每 10 分钟把 GEO 和心跳记录对一遍，移除"在 GEO 里却从来没有心跳"的孤儿司机
    // （数据重置、老版本遗留）。这类司机心跳下线扫不到、派单惰性清理也要等有订单才会碰到
    @Scheduled(fixedDelayString = "${ride-dispatch.geo-reconcile-interval-ms:600000}",
            initialDelayString = "${ride-dispatch.geo-reconcile-initial-delay-ms:60000}")
    public void reconcileGeo() {
        for (ServiceType type : ServiceType.values()) {
            String geoKey = properties.geoKey(type);
            long removed = 0;
            // ZSCAN 分批遍历，不用 ZRANGE 一次取全部：成员很多时，一条大命令会让单线程的 Redis 卡住
            try (Cursor<ZSetOperations.TypedTuple<String>> cursor = redis.opsForZSet()
                    .scan(geoKey, ScanOptions.scanOptions().count(RECONCILE_BATCH).build())) {
                List<String> batch = new ArrayList<>(RECONCILE_BATCH);
                while (cursor.hasNext()) {
                    batch.add(cursor.next().getValue());
                    if (batch.size() == RECONCILE_BATCH) {
                        removed += removeIfNoHeartbeat(geoKey, batch);
                        batch.clear();
                    }
                }
                if (!batch.isEmpty()) {
                    removed += removeIfNoHeartbeat(geoKey, batch);
                }
            }
            if (removed > 0) {
                // 正常运行时应该是 0；出现了说明有数据不一致，值得看一眼是怎么来的
                log.warn("对账：从 {} 移出 {} 个没有心跳记录的司机", geoKey, removed);
            }
        }
    }

    // 叫车助手的线上对话记录：超过保留天数就删。只删线上（有乘客原话），评测记录是各提示词版本的对比历史，保留。
    // 没有关联表，不用像清理订单那样先查 id，直接 DELETE ... LIMIT（走 idx_created 范围查找），每批一个小事务
    @Scheduled(cron = "${ride-dispatch.trace-cleanup-cron:0 23 3 * * *}")
    public void cleanOldTraces() throws InterruptedException {
        if (properties.traceRetentionDays() <= 0) return;
        LocalDateTime before = LocalDateTime.now().minusDays(properties.traceRetentionDays());
        int total = 0;
        for (int batch = 0; batch < MAX_BATCHES_PER_RUN; batch++) {
            int deleted = traceMapper.delete(new LambdaQueryWrapper<AssistantTrace>()
                    .eq(AssistantTrace::getSource, "ONLINE")
                    .lt(AssistantTrace::getCreatedAt, before)
                    .last("LIMIT " + DELETE_BATCH));
            total += deleted;
            if (deleted < DELETE_BATCH) break;
            Thread.sleep(100);   // 批与批之间歇一下，把数据库让给正常请求
        }
        if (total > 0) log.info("清理叫车助手对话记录 {} 条（{} 天以前）", total, properties.traceRetentionDays());
    }

    // Java 怎么把参数传给 Lua：execute(脚本, key 列表, 其余参数...)。
    // key 列表依次成为 Lua 里的 KEYS[1]、KEYS[2]；后面的可变参数依次成为 ARGV[1]、ARGV[2]……，一律按字符串传入。
    // 所以这里一批 500 个司机 ID 就是 ARGV[1]～ARGV[500]，脚本里用 ipairs(ARGV) 逐个取
    private long removeIfNoHeartbeat(String geoKey, List<String> ids) {
        Long n = redis.execute(REMOVE_IF_NO_HEARTBEAT, List.of(geoKey, DriverService.HEARTBEAT_KEY), ids.toArray());
        return n == null ? 0 : n;
    }
}
