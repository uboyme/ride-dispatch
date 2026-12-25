package com.caojie.ridedispatch.assistant.agent;

import com.caojie.ridedispatch.assistant.rule.RuleBook;
import com.caojie.ridedispatch.assistant.trip.TripQuery;
import com.caojie.ridedispatch.assistant.trip.TripReplies;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

import java.util.List;

// 给模型用的工具，全部只读。下单、取消、改价永远不加进来：有后果的操作必须乘客自己点。
// 不是 Spring Bean：每次请求 new 一个，乘客 id 来自 token、创建时就定死。
// 模型看不到也传不进乘客 id，被骗了也只能查到当前乘客自己的订单
public class AgentTools {

    static final String NO_ORDER = "乘客现在没有进行中的订单。";
    // 明确告诉模型"没有"，不返回空：空结果容易让它自己编一条规则
    static final String NO_RULE = "没有找到相关规则。请如实告诉乘客你不清楚，不要自己编。";

    private final long passengerId;
    private final TripQuery tripQuery;
    private final RuleBook ruleBook;
    private final long freeCancellationMinutes;

    public AgentTools(long passengerId, TripQuery tripQuery, RuleBook ruleBook, long freeCancellationMinutes) {
        this.passengerId = passengerId;
        this.tripQuery = tripQuery;
        this.ruleBook = ruleBook;
        this.freeCancellationMinutes = freeCancellationMinutes;
    }

    @Tool(name = "get_trip_progress",
            description = "查乘客当前这一单的进度：订单状态、车辆信息、司机还有多远、大约几分钟到")
    public String tripProgress() {
        return tripQuery.progress(passengerId).map(TripReplies::progress).orElse(NO_ORDER);
    }

    @Tool(name = "get_cancel_fee",
            description = "算乘客当前这一单现在取消要收多少钱。只计算，不会取消订单")
    public String cancelFee() {
        return tripQuery.cancelQuote(passengerId)
                .map(q -> TripReplies.cancelFee(q, freeCancellationMinutes)).orElse(NO_ORDER);
    }

    @Tool(name = "search_rules",
            description = "查平台规则原文：取消费怎么收、没司机接单会怎样、车费怎么算、能不能预约。"
                    + "问规则或原因时用；问当前这一单现在取消收多少钱，用 get_cancel_fee")
    public String searchRules(@ToolParam(description = "要查的问题，用乘客的原话") String question) {
        List<String> found = ruleBook.search(question);
        return found.isEmpty() ? NO_RULE : String.join("\n", found);
    }
}