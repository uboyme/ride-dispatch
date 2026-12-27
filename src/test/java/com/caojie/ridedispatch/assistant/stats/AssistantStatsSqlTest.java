package com.caojie.ridedispatch.assistant.stats;

import com.caojie.ridedispatch.entity.AssistantTrace;
import com.caojie.ridedispatch.mapper.AssistantTraceMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

// 用真的 MySQL 跑统计 SQL。时间写在 2099 年，和本地已有的对话分开；事务结束自动回滚，不留数据
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Transactional
class AssistantStatsSqlTest {

    private static final LocalDateTime DAY1 = LocalDateTime.of(2099, 1, 1, 10, 0);

    @Autowired private AssistantTraceMapper mapper;

    private AssistantTrace row(String session, String outcome, int ms) {
        AssistantTrace t = new AssistantTrace();
        t.setSessionId(session);
        t.setPassengerId(999_200L);
        t.setSource("ONLINE");
        t.setOutcome(outcome);
        t.setTotalMs(ms);
        t.setPromptVersion("test");
        t.setPromptTokens(1000);
        t.setCompletionTokens(50);
        t.setCreatedAt(DAY1);
        return t;
    }

    @Test
    void countsConversationsNotSentences() {
        // 第一次对话：问了一句，出了两张卡（中间改过目的地），最后下单
        mapper.insert(row("a", "NEED_CHOICE", 1000));
        AssistantTrace card1 = row("a", "CARD", 2000), card2 = row("a", "CARD", 3000);
        card1.setCardId("card-1");
        card2.setCardId("card-2");
        card2.setOrdered(true);
        mapper.insert(card1);
        mapper.insert(card2);
        // 第二次对话，第二天：只提问，走了 ReAct
        AssistantTrace ask = row("b", "ANSWERED", 4000);
        ask.setAgent("{\"promptTokens\": 3000, \"completionTokens\": 100}");
        ask.setCreatedAt(DAY1.plusDays(1));
        mapper.insert(ask);
        // 点候选：不调模型，很快。不能拉低平均耗时
        AssistantTrace click = row("b", "NEED_CHOICE", 10);
        click.setPromptVersion(null);
        click.setPromptTokens(null);
        click.setCompletionTokens(null);
        mapper.insert(click);
        // 评测的记录：不能算进来
        AssistantTrace eval = row("run-1", null, 1);
        eval.setSource("EVAL");
        mapper.insert(eval);

        LocalDateTime since = DAY1.toLocalDate().atStartOfDay();
        StatsSummary s = mapper.summary(since);
        assertThat(s.getTurns()).isEqualTo(5);
        assertThat(s.getSessions()).isEqualTo(2);
        assertThat(s.getCarded()).isEqualTo(1);        // 两张卡，但是同一次对话
        assertThat(s.getOrdered()).isEqualTo(1);
        assertThat(s.getModelTurns()).isEqualTo(4);
        assertThat(s.getAvgMs()).isEqualTo(2500);      // (1000+2000+3000+4000)/4，没算那次 10 毫秒的点击
        assertThat(s.getInputTokens()).isEqualTo(7000);   // 听懂 4×1000 + ReAct 3000
        assertThat(s.getOutputTokens()).isEqualTo(300);

        assertThat(mapper.nthFastestMs(since, 3)).isEqualTo(4000);
        assertThat(mapper.outcomes(since)).contains(new OutcomeCount("CARD", 2), new OutcomeCount("ANSWERED", 1));
        assertThat(mapper.daily(since)).containsExactlyInAnyOrder(
                new DaySessions(DAY1.toLocalDate(), 2), new DaySessions(DAY1.toLocalDate().plusDays(1), 1));
    }

    @Test
    void nothingYetGivesZeros() {
        StatsSummary s = mapper.summary(LocalDateTime.of(2100, 1, 1, 0, 0));
        assertThat(s.getTurns()).isZero();
        assertThat(s.getAvgMs()).isZero();
        assertThat(s.getInputTokens()).isZero();
    }
}
