package com.caojie.ridedispatch.assistant.rule;

import com.caojie.ridedispatch.entity.RuleVector;
import com.caojie.ridedispatch.mapper.RuleVectorMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

// 用真的 MySQL 存取一遍。事务结束自动回滚，不留数据
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Transactional
class RuleVectorSqlTest {

    @Autowired private RuleVectorMapper mapper;

    @Test
    void savesOnceAndReadsBackTheSameNumbers() {
        float[] numbers = new float[1024];
        numbers[0] = 0.5f;
        numbers[1023] = -0.25f;
        RuleVector v = new RuleVector();
        v.setTextHash("0".repeat(32));
        v.setVector(RuleVectorStore.encode(numbers));

        assertThat(mapper.saveIfAbsent(v)).isEqualTo(1);
        assertThat(mapper.saveIfAbsent(v)).isZero();     // 再存一次：跳过，不报错

        List<RuleVector> found = mapper.selectByIds(List.of(v.getTextHash()));
        assertThat(found).singleElement()
                .satisfies(r -> assertThat(RuleVectorStore.decode(r.getVector())).isEqualTo(numbers));
    }
}
