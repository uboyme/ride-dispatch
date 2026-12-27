package com.caojie.ridedispatch.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.caojie.ridedispatch.assistant.stats.DaySessions;
import com.caojie.ridedispatch.assistant.stats.OutcomeCount;
import com.caojie.ridedispatch.assistant.stats.StatsSummary;
import com.caojie.ridedispatch.entity.AssistantTrace;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;

// 看板统计都只看线上对话（source = 'ONLINE'），评测跑出来的几千条不能混进来
public interface AssistantTraceMapper extends BaseMapper<AssistantTrace> {

    // 一次对话有好几句，所以数"多少次对话"要按 session_id 去重：
    // IF(条件, session_id, NULL) 不满足就变成 NULL，COUNT 不数 NULL，得到的就是"满足条件的对话数"。
    // 平均耗时只算调了模型的：点候选按钮不调模型，只要 0.1 秒，混进来平均值会好看得不真实。
    // token 有两处：听懂那次在单独的列里，ReAct 那几次在 agent 这个 JSON 里，要加起来
    @Select("""
            SELECT COUNT(*)                                                    AS turns,
                   COUNT(DISTINCT session_id)                                  AS sessions,
                   COUNT(DISTINCT IF(card_id IS NOT NULL, session_id, NULL))   AS carded,
                   COUNT(DISTINCT IF(ordered, session_id, NULL))               AS ordered,
                   COUNT(prompt_version)                                       AS model_turns,
                   COALESCE(AVG(IF(prompt_version IS NOT NULL, total_ms, NULL)), 0) AS avg_ms,
                   COALESCE(SUM(prompt_tokens), 0)
                     + COALESCE(SUM(CAST(agent->>'$.promptTokens' AS UNSIGNED)), 0)     AS input_tokens,
                   COALESCE(SUM(completion_tokens), 0)
                     + COALESCE(SUM(CAST(agent->>'$.completionTokens' AS UNSIGNED)), 0) AS output_tokens
            FROM assistant_trace
            WHERE source = 'ONLINE' AND created_at >= #{since}
            """)
    StatsSummary summary(LocalDateTime since);

    // 从快到慢排好队，取第 offset 个（从 0 数）。MySQL 没有现成的 P95 函数
    @Select("""
            SELECT total_ms FROM assistant_trace
            WHERE source = 'ONLINE' AND created_at >= #{since} AND prompt_version IS NOT NULL
            ORDER BY total_ms LIMIT 1 OFFSET #{offset}
            """)
    Integer nthFastestMs(@Param("since") LocalDateTime since, @Param("offset") long offset);

    @Select("""
            SELECT outcome, COUNT(*) AS turns FROM assistant_trace
            WHERE source = 'ONLINE' AND created_at >= #{since} AND outcome IS NOT NULL
            GROUP BY outcome ORDER BY turns DESC
            """)
    List<OutcomeCount> outcomes(LocalDateTime since);

    @Select("""
            SELECT DATE(created_at) AS day, COUNT(DISTINCT session_id) AS sessions FROM assistant_trace
            WHERE source = 'ONLINE' AND created_at >= #{since}
            GROUP BY DATE(created_at)
            """)
    List<DaySessions> daily(LocalDateTime since);
}