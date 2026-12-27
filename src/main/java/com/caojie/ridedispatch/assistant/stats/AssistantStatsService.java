package com.caojie.ridedispatch.assistant.stats;

import com.caojie.ridedispatch.assistant.stats.AssistantStats.Funnel;
import com.caojie.ridedispatch.mapper.AssistantTraceMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

// 助手看板的统计：每分钟最多算一次，所有人共用。
// 过期的那一刻如果有 100 个人同时打开，不能让 100 个人都去查库（缓存击穿），只放一个人去算
@Slf4j
@Service
@RequiredArgsConstructor
public class AssistantStatsService {

    private static final long FRESH_MS = 60_000;
    private static final int DAYS = 7;   // 含今天

    private final AssistantTraceMapper mapper;
    private final LlmPrice price;

    private final ReentrantLock lock = new ReentrantLock();
    private volatile AssistantStats cached;

    public AssistantStats get() {
        //old 保存的是当前请求刚进来时看到的那份结果
        //cached 是所有线程共享的变量，在当前线程执行过程中，其他线程可能已经更新它了。
        AssistantStats old = cached;
        if (isFresh(old)) return old;

        // 要重新算了。和地图快照不同：地图晚 1 秒车就跳了，所以大家等新的；
        // 统计晚一分钟没人在意，所以只有抢到锁的去算，其他人先拿旧的走，谁也不用等
        if (old == null) lock.lock();                 // 第一次还没有旧的，只能等.表示获取锁，拿不到就阻塞等待。
        else if (!lock.tryLock()) return old;         //如果我没有抢到锁，说明有人正在重新计算，那我就直接拿之前的统计结果返回。
        try {
            if (isFresh(cached)) return cached;       // 等锁的时候，别人已经算好了
            cached = build();
            return cached;
        } catch (RuntimeException e) {
            if (old == null) throw e;
            log.warn("助手统计没算出来，先用旧的", e);
            return old;
        } finally {
            lock.unlock();
        }
    }

    private boolean isFresh(AssistantStats s) {
        return s != null && now() - s.generatedAt() < FRESH_MS;
    }

    private AssistantStats build() {
        LocalDate first = LocalDate.now().minusDays(DAYS - 1);//day-1因为最近7天包含今天。
        LocalDateTime since = first.atStartOfDay();

        StatsSummary s = mapper.summary(since);
        // P95：从快到慢排，第 95% 个。比如 100 个取第 95 个，下标从 0 数就是 94
        long offset = Math.max(0, (long) Math.ceil(s.getModelTurns() * 0.95) - 1);
        Integer p95 = mapper.nthFastestMs(since, offset);

        return new AssistantStats(now(), DAYS, s.getTurns(),
                new Funnel(s.getSessions(), s.getCarded(), s.getOrdered()),
                Math.round(s.getAvgMs()), p95 == null ? 0 : p95,
                price.yuan(s.getInputTokens(), s.getOutputTokens()),
                mapper.outcomes(since), fillDays(first, mapper.daily(since)));
    }

    // 没人说话的那天，SQL 里没有这一行。补成 0，不然图上会少一天，看着像连续的
    private static List<DaySessions> fillDays(LocalDate first, List<DaySessions> rows) {
        Map<LocalDate, Long> byDay = rows.stream().collect(Collectors.toMap(DaySessions::getDay, DaySessions::getSessions));
        return IntStream.range(0, DAYS).mapToObj(first::plusDays)
                .map(d -> new DaySessions(d, byDay.getOrDefault(d, 0L))).toList();
    }

    long now() { return System.currentTimeMillis(); }   // 单独一个方法，测试里好拨时间
}