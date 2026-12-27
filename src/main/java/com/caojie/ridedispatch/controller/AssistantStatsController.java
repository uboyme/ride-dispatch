package com.caojie.ridedispatch.controller;

import com.caojie.ridedispatch.assistant.stats.AssistantStats;
import com.caojie.ridedispatch.assistant.stats.AssistantStatsService;
import com.caojie.ridedispatch.auth.PublicApi;
import com.caojie.ridedispatch.common.Result;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@PublicApi   // 只有汇总数字，没有乘客说的话，谁都能看
@Tag(name = "AI 叫车助手看板", description = "最近 7 天的使用情况")
@RestController
@RequestMapping("/assistant/stats")
@RequiredArgsConstructor
public class AssistantStatsController {
    private final AssistantStatsService statsService;

    @Operation(summary = "助手统计", description = "对话量、转化、耗时、花费；每分钟最多算一次，所有人共用")
    @GetMapping
    public Result<AssistantStats> stats() {
        return Result.ok(statsService.get());
    }
}