package com.caojie.ridedispatch.assistant.stats;

import com.caojie.ridedispatch.mapper.AssistantTraceMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AssistantStatsServiceTest {

    private final AssistantTraceMapper mapper = mock(AssistantTraceMapper.class);
    private volatile long clock = 1_000_000;
    private final AssistantStatsService service = new AssistantStatsService(mapper,
            new LlmPrice(new BigDecimal("0.8"), new BigDecimal("2"))) {
        @Override
        long now() { return clock; }
    };

    private static StatsSummary summary(long turns) {
        StatsSummary s = new StatsSummary();
        s.setTurns(turns);
        s.setSessions(40);
        s.setCarded(30);
        s.setOrdered(20);
        s.setModelTurns(100);
        s.setAvgMs(1523.6);
        s.setInputTokens(1_000_000);
        s.setOutputTokens(50_000);
        return s;
    }

    @BeforeEach
    void setUp() {
        when(mapper.summary(any())).thenReturn(summary(120));
        when(mapper.nthFastestMs(any(), anyLong())).thenReturn(3400);
        when(mapper.outcomes(any())).thenReturn(List.of(new OutcomeCount("CARD", 30)));
        when(mapper.daily(any())).thenReturn(List.of(new DaySessions(LocalDate.now(), 40)));
    }

    @Test
    void numbersComeOutRight() {
        AssistantStats s = service.get();
        assertThat(s.funnel()).isEqualTo(new AssistantStats.Funnel(40, 30, 20));
        assertThat(s.avgMs()).isEqualTo(1524);
        // 输入 100 万 × 0.8 + 输出 5 万 × 2 / 100 万 = 0.9 元
        assertThat(s.costYuan()).isEqualByComparingTo("0.9");
        verify(mapper).nthFastestMs(any(), eq(94L));   // 100 个里的第 95 个，从 0 数是 94
    }

    @Test
    void daysWithoutAnyoneAreFilledWithZero() {
        List<DaySessions> daily = service.get().daily();
        assertThat(daily).hasSize(7);
        assertThat(daily.getFirst()).isEqualTo(new DaySessions(LocalDate.now().minusDays(6), 0));
        assertThat(daily.getLast()).isEqualTo(new DaySessions(LocalDate.now(), 40));
    }

    @Test
    void emptyTableIsNotAnError() {
        when(mapper.summary(any())).thenReturn(new StatsSummary());
        when(mapper.nthFastestMs(any(), anyLong())).thenReturn(null);
        AssistantStats s = service.get();
        assertThat(s.p95Ms()).isZero();
        assertThat(s.costYuan()).isZero();
        verify(mapper).nthFastestMs(any(), eq(0L));    // 不能算出 -1，OFFSET -1 是语法错误
    }

    @Test
    void sharedForOneMinute() {
        service.get();
        clock += 59_000;
        service.get();
        verify(mapper, times(1)).summary(any());
        clock += 2_000;
        service.get();
        verify(mapper, times(2)).summary(any());
    }

    // 刚启动还没有缓存，50 个人同时打开：只算一次，其他人等它
    @Test
    void firstVisitorsShareOneCalculation() throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        when(mapper.summary(any())).thenAnswer(i -> { Thread.sleep(200); return summary(120); });
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<AssistantStats>> results = new ArrayList<>();
            for (int i = 0; i < 50; i++) results.add(pool.submit(() -> { start.await(); return service.get(); }));
            start.countDown();
            for (Future<AssistantStats> f : results) assertThat(f.get(5, TimeUnit.SECONDS).turns()).isEqualTo(120);
        }
        verify(mapper, times(1)).summary(any());
    }

    // 过期了，一个人正在算：其他人马上拿到旧的，不排队
    @Test
    void whileOneIsCalculatingOthersGetTheOldOneImmediately() throws Exception {
        service.get();
        clock += 61_000;
        CountDownLatch calculating = new CountDownLatch(1), finish = new CountDownLatch(1);
        when(mapper.summary(any())).thenAnswer(i -> { calculating.countDown(); finish.await(); return summary(999); });
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<AssistantStats> first = pool.submit(service::get);
            calculating.await();
            assertThat(pool.submit(service::get).get(1, TimeUnit.SECONDS).turns()).isEqualTo(120);
            finish.countDown();
            assertThat(first.get(5, TimeUnit.SECONDS).turns()).isEqualTo(999);
        }
    }

    @Test
    void databaseErrorKeepsTheOldNumbers() {
        service.get();
        clock += 61_000;
        when(mapper.summary(any())).thenThrow(new IllegalStateException("数据库连不上"));
        assertThat(service.get().turns()).isEqualTo(120);
    }

    @Test
    void databaseErrorOnFirstVisitIsReported() {
        when(mapper.summary(any())).thenThrow(new IllegalStateException("数据库连不上"));
        assertThatThrownBy(service::get).isInstanceOf(IllegalStateException.class);
        // 出错后锁要放开，数据库恢复了就能算出来
        doReturn(summary(120)).when(mapper).summary(any());
        assertThat(service.get().turns()).isEqualTo(120);
    }
}
