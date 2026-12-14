package com.caojie.ridedispatch.controller;

import com.caojie.ridedispatch.assistant.AssistantReply;
import com.caojie.ridedispatch.assistant.AssistantService;
import com.caojie.ridedispatch.common.Result;
import com.caojie.ridedispatch.dto.ChatRequest;
import com.caojie.ridedispatch.dto.ConfirmCardRequest;
import com.caojie.ridedispatch.entity.RideOrder;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

@Tag(name = "AI 叫车助手", description = "对话叫车：听懂 → 确定地点 → 确认卡 → 下单")
@RestController
@RequestMapping("/assistant")
public class AssistantController {

    private final AssistantService assistantService;

    public AssistantController(AssistantService assistantService) {
        this.assistantService = assistantService;
    }

    @Operation(summary = "对话", description = "打字传 text，点候选传 choiceIndex。起点终点都确定后返回确认卡")
    @PostMapping("/chat")
    public Result<AssistantReply> chat(@Valid @RequestBody ChatRequest req) {
        return Result.ok(assistantService.chat(req.passengerId(), req.text(), req.choiceIndex()));
    }

    @Operation(summary = "确认叫车", description = "用确认卡里的起终点和预估价下单。卡 5 分钟过期，只能由卡的主人确认")
    @PostMapping("/cards/{cardId}/confirm")
    public Result<RideOrder> confirm(@PathVariable String cardId, @Valid @RequestBody ConfirmCardRequest req) {
        return Result.ok(assistantService.confirm(req.passengerId(), cardId));
    }
}