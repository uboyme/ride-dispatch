package com.caojie.ridedispatch.assistant.llm;

import com.caojie.ridedispatch.assistant.AssistantProperties;
import com.caojie.ridedispatch.common.BizException;
import com.caojie.ridedispatch.common.DailyQuota;
import com.caojie.ridedispatch.common.ErrorCode;
import com.caojie.ridedispatch.config.RideDispatchProperties;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;

import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

// 调模型的唯一入口：并发上限 → 熔断 → 每日上限 → 真正调用，顺序不能换。
// 听懂一句话、ReAct 的每一步都从这里过。各写各的话，新加的调用很容易漏掉某一道，
// 上限和熔断就只管得住一部分
@Slf4j
@Component
public class LlmGate {

    private final DailyQuota dailyQuota;
    private final RideDispatchProperties props;
    private final AssistantProperties assistantProps;
    // 舱壁：同时最多几个请求在等模型。公平模式：等待的请求按先来后到拿名额
    private final Semaphore llmPermits;
    private final CircuitBreaker llmCircuitBreaker;

    // 结果，加上这次调用本身的耗时（不含排队等名额的时间）
    public record Timed<T>(T value, long ms) {}

    public LlmGate(DailyQuota dailyQuota, RideDispatchProperties props,
                   AssistantProperties assistantProps, CircuitBreaker llmCircuitBreaker) {
        this.dailyQuota = dailyQuota;
        this.props = props;
        this.assistantProps = assistantProps;
        this.llmPermits = new Semaphore(assistantProps.llmMaxConcurrent(), true);
        this.llmCircuitBreaker = llmCircuitBreaker;
    }

    // modelCall 里只写"调模型"这一句，别的都由这里管
    public <T> Timed<T> call(Supplier<T> modelCall) {
        // 拿名额必须写在 try 外面：拿不到时直接抛异常，不能走到 finally 里 release。
        // 写进 try 的话，每次"没拿到"都会多还一个名额，上限会越用越大，最后等于没限
        acquirePermit();
        try {
            return guarded(modelCall);
        } finally {
            llmPermits.release();
        }
    }

    // 名额满了最多等一小会儿，等不到就回"助手有点忙"，不让线程一直卡着
    private void acquirePermit() {
        try {
            if (!llmPermits.tryAcquire(assistantProps.llmAcquireTimeout().toMillis(), TimeUnit.MILLISECONDS)) {
                log.warn("模型并发已满（上限 {}），本次请求被拒", assistantProps.llmMaxConcurrent());
                throw new BizException(ErrorCode.ASSISTANT_BUSY);
            }
        } catch (InterruptedException e) {
            // 等待中线程被中断（比如应用正在关闭）：恢复中断标记，按"忙"处理
            Thread.currentThread().interrupt();
            throw new BizException(ErrorCode.ASSISTANT_BUSY);
        }
    }

    private <T> Timed<T> guarded(Supplier<T> modelCall) {
        // 熔断打开：模型最近大面积失败，直接快速失败。不白等 17 秒，也不占每日名额
        if (!llmCircuitBreaker.tryAcquirePermission()) {
            throw new BizException(ErrorCode.LLM_CIRCUIT_OPEN);
        }
        // 每日上限在调模型的 try 外面：名额用完要原样报 50304，不能被下面的 catch 改成"模型不可用"
        if (!dailyQuota.tryConsume("llm-calls", props.rateLimit().dailyLlmCalls())) {
            // 拿了熔断器的许可却没调模型，要还回去：半开时只放 2 个试探请求，
            // 不还的话许可被白白占掉，熔断器会一直卡在半开
            llmCircuitBreaker.releasePermission();
            throw new BizException(ErrorCode.DAILY_QUOTA_EXCEEDED);
        }

        long t0 = System.nanoTime();
        T value;
        try {
            value = modelCall.get();
        } catch (RuntimeException e) {
            long elapsed = System.nanoTime() - t0;
            if (isBadOutput(e)) {
                // 模型正常回了话，只是内容不是要的 JSON：多半是乘客这句话把它带偏了（比如"不要输出 JSON"）。
                // 模型是活的，按成功记给熔断器。记成失败的话，一个乘客连发几句就能让所有人的助手停 30 秒
                llmCircuitBreaker.onSuccess(elapsed, TimeUnit.NANOSECONDS);
                log.warn("模型输出无法解析，耗时 {} ms：{}", elapsed / 1_000_000, e.toString());
                throw new BizException(ErrorCode.LLM_BAD_OUTPUT);
            }
            // 超时（已按配置重试过）、限流、服务端错误、欠费、服务返回坏数据……都归为"助手暂时不可用"：
            // 乘客看到能理解的提示，追踪表里也能和代码 bug（50000）区分开。
            // 同时告诉熔断器这次失败了：失败率够高就会跳闸
            llmCircuitBreaker.onError(elapsed, TimeUnit.NANOSECONDS, e);
            log.warn("调用大模型失败，耗时 {} ms：{}", elapsed / 1_000_000, e.toString());
            throw new BizException(ErrorCode.LLM_UNAVAILABLE);
        }
        long elapsed = System.nanoTime() - t0;
        llmCircuitBreaker.onSuccess(elapsed, TimeUnit.NANOSECONDS);
        return new Timed<>(value, elapsed / 1_000_000);
    }

    // 是不是"模型回了话，但内容解析不了"：异常链里有 Jackson 3 的异常。
    // 实验看到：回 "2"、回 {"answer":2} 都抛 tools.jackson 的 MismatchedInputException；
    // 用父类 JacksonException，回一段纯文字（JSON 语法都不对）的情况也算进来。
    // 网络、超时、限流这些错误来自 OpenAI SDK，异常链里没有 tools.jackson 的异常：服务返回坏数据时
    // 抛的是 com.openai.errors.OpenAIInvalidDataException（LlmBadOutputTest 两面都验证）。
    // 注意项目里有两个 JacksonException：这里必须是新版 tools.jackson 的；OpenAI SDK 内部用旧版 com.fasterxml，
    // import 成旧版的话判断条件会整个反过来（踩过一次：两个用例一起红，方向正好相反）
    // public：评测的"无护栏"模式绕开了护栏直接调模型，要用同一个判断区分"被带偏"和"调用失败"
    public static boolean isBadOutput(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof JacksonException) {
                return true;
            }
        }
        return false;
    }
}