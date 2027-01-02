package com.caojie.ridedispatch.controller;

import com.caojie.ridedispatch.assistant.AssistantAvailability;
import com.caojie.ridedispatch.assistant.AssistantReply;
import com.caojie.ridedispatch.assistant.AssistantService;
import com.caojie.ridedispatch.auth.CurrentUser;
import com.caojie.ridedispatch.auth.RequireRole;
import com.caojie.ridedispatch.auth.Role;
import com.caojie.ridedispatch.common.BizException;
import com.caojie.ridedispatch.common.ErrorCode;
import com.caojie.ridedispatch.common.RateLimiter;
import com.caojie.ridedispatch.common.Result;
import com.caojie.ridedispatch.config.RideDispatchProperties;
import com.caojie.ridedispatch.dto.ChatRequest;
import com.caojie.ridedispatch.entity.RideOrder;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;

// 只有乘客能用；乘客是谁由 token 决定，请求里不再传 passengerId
@RequireRole(Role.PASSENGER)
@Slf4j
@Tag(name = "AI 叫车助手", description = "对话叫车：听懂 → 确定地点 → 确认卡 → 下单")
@RestController
@RequestMapping("/assistant")
public class AssistantController {

    // 一轮对话最多等 40 秒：正常几秒就完成，40 秒还没完说明卡住了，主动断开。
    // 要比 ReActAgent 最坏的 35 秒长，不然答案刚出来，连接已经断了
    private static final long STREAM_TIMEOUT_MS = 40_000;

    private final AssistantService assistantService;
    private final ThreadPoolExecutor assistantExecutor;
    private final RateLimiter rateLimiter;
    private final RideDispatchProperties props;
    private final AssistantAvailability availability;

    public AssistantController(AssistantService assistantService, ThreadPoolExecutor assistantExecutor, RateLimiter rateLimiter, RideDispatchProperties props, AssistantAvailability availability) {
        this.assistantService = assistantService;
        this.assistantExecutor = assistantExecutor;
        this.rateLimiter = rateLimiter;
        this.props = props;
        this.availability = availability;
    }

    @Operation(summary = "对话", description = "打字传 text，点候选传 choiceIndex。起点终点都确定后返回确认卡")
    @PostMapping("/chat")
    public Result<AssistantReply> chat(CurrentUser user, @Valid @RequestBody ChatRequest req, HttpServletRequest request) {
        availability.requireEnabled();
        checkRate(user,request);
        checkTextOrChoice(req);
        return Result.ok(assistantService.chat(user.id(), req.text(), req.choiceIndex()));
    }

    @Operation(summary = "对话（流式）",
            description = "SSE：先推若干 stage 事件（进展），最后推一个 reply 事件（和 /chat 的 data 相同）；出错推 error 事件")
    @PostMapping(value = "/chat/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter chatStream(CurrentUser user, @Valid @RequestBody ChatRequest req, HttpServletResponse response, HttpServletRequest request) {
        availability.requireEnabled();
        checkRate(user,request);
        checkTextOrChoice(req);
        // 告诉 Nginx 不要缓冲这个响应：不然它会攒够一批才转发，进展事件就失去了意义
        response.setHeader("X-Accel-Buffering", "no");

        SseEmitter emitter = new SseEmitter(STREAM_TIMEOUT_MS);
        try {
            assistantExecutor.execute(() -> {
                try {
                    AssistantReply reply = assistantService.chat(user.id(), req.text(), req.choiceIndex(),
                            text -> send(emitter, "stage", Map.of("text", text)));
                    send(emitter, "reply", reply);
                } catch (BizException e) {
                    send(emitter, "error", Map.of("code", e.getErrorCode().getCode(), "message", e.getMessage()));
                } catch (Exception e) {
                    log.error("流式对话失败 passengerId={}", user.id(), e);
                    send(emitter, "error", Map.of("code", ErrorCode.SYSTEM_ERROR.getCode(),
                            "message", ErrorCode.SYSTEM_ERROR.getMessage()));
                } finally {
                    emitter.complete();
                }
            });
        } catch (RejectedExecutionException e) {
            // 线程池和队列都满了：直接告诉用户忙，不排队
            throw new BizException(ErrorCode.ASSISTANT_BUSY);
        }
        return emitter;
    }

    // 发一个事件；客户端已经断开时会失败，返回 false，不再往外抛
    private static boolean send(SseEmitter emitter, String event, Object data) {
        try {
            emitter.send(SseEmitter.event().name(event).data(data));
            return true;
        } catch (IOException | IllegalStateException e) {
            return false;
        }
    }

    // 一次请求要么打字，要么点选项
    private static void checkTextOrChoice(ChatRequest req) {
        boolean hasText = req.text() != null && !req.text().isBlank();
        if (hasText && req.choiceIndex() != null) {
            throw new BizException(ErrorCode.PARAM_INVALID, "text 和 choiceIndex 只能传一个");
        }
    }

    @Operation(summary = "确认叫车", description = "用确认卡里的起终点和预估价下单。卡 5 分钟过期，只能由卡的主人确认")
    @PostMapping("/cards/{cardId}/confirm")
    public Result<RideOrder> confirm(CurrentUser user, @PathVariable String cardId) {
        return Result.ok(assistantService.confirm(user.id(), cardId));
    }

    // 两道限流：按乘客（正常用户狂点）+ 按 IP（一个人不停换游客身份）
    private void checkRate(CurrentUser user, HttpServletRequest request) {
        var limit = props.rateLimit();
        rateLimiter.check("assistant:" + user.id(), limit.assistantCapacity(), limit.assistantPerSecond());
        rateLimiter.check("assistant-ip:" + request.getRemoteAddr(),
                limit.assistantIpCapacity(), limit.assistantIpPerSecond());
    }

    @Operation(summary = "助手状态", description = "页面打开时先查：不可用就直接显示下单表单，不让乘客白打字")
    @RequireRole({Role.PASSENGER, Role.ADMIN})
    @GetMapping("/status")
    public Result<AssistantAvailability.Status> status() {
        return Result.ok(availability.status());
    }

    @Operation(summary = "开关助手（管理员）", description = "enabled=false 后所有对话直接返回 50305，立即生效，不用重启")
    @RequireRole(Role.ADMIN)
    @PutMapping("/switch")
    public Result<AssistantAvailability.Status> setSwitch(@RequestParam boolean enabled) {
        availability.setEnabled(enabled);
        log.warn("管理员把叫车助手{}", enabled ? "打开" : "关闭");
        return Result.ok(availability.status());
    }
}
