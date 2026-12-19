package com.caojie.ridedispatch.job;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.caojie.ridedispatch.entity.AssistantTrace;
import com.caojie.ridedispatch.mapper.AssistantTraceMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class TraceCleanupTest {

    private static final long PASSENGER = 999_200L;

    @Autowired private MaintenanceJob job;
    @Autowired private AssistantTraceMapper traceMapper;

    @Test
    void deletesOnlyOldOnlineTraces() throws InterruptedException {
        long oldOnline = insert("ONLINE", 31);    // 超过 30 天的线上记录：删
        long newOnline = insert("ONLINE", 29);    // 没到 30 天：留
        long oldEval = insert("EVAL", 31);        // 评测记录再旧也留

        job.cleanOldTraces();

        assertThat(traceMapper.selectById(oldOnline)).isNull();
        assertThat(traceMapper.selectById(newOnline)).isNotNull();
        assertThat(traceMapper.selectById(oldEval)).isNotNull();
    }

    // 直接写一条指定天数以前的记录：created_at 手动填，不用数据库默认值
    private long insert(String source, int daysAgo) {
        AssistantTrace t = new AssistantTrace();
        t.setPassengerId(PASSENGER);
        t.setSource(source);
        t.setTotalMs(0);
        t.setCreatedAt(LocalDateTime.now().minusDays(daysAgo));
        traceMapper.insert(t);
        return t.getId();
    }

    @AfterEach
    void cleanUp() {
        traceMapper.delete(new LambdaQueryWrapper<AssistantTrace>().eq(AssistantTrace::getPassengerId, PASSENGER));
    }
}
