package com.caojie.ridedispatch.assistant.agent;

import com.caojie.ridedispatch.assistant.rule.RuleBook;
import com.caojie.ridedispatch.assistant.rule.RulePassage;
import com.caojie.ridedispatch.assistant.trip.TripQuery;
import com.caojie.ridedispatch.assistant.trip.TripReplies;
import com.caojie.ridedispatch.config.RideDispatchProperties;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

import java.util.ArrayList;
import java.util.List;

// 给模型用的工具，全部只读。下单、取消、改价永远不加进来：有后果的操作必须乘客自己点。
// 不是 Spring Bean：每次请求 new 一个，乘客 id 来自 token、创建时就定死。
// 模型看不到也传不进乘客 id，被骗了也只能查到当前乘客自己的订单
public class AgentTools {

    // 结果里写明是谁的单：不写的话，乘客问"我妈那辆车到哪了"，模型会把他自己的单说成他妈妈的
    static final String OWNER = "【提问的乘客本人的单，不是别人的】";
    static final String NO_ORDER = "乘客现在没有进行中的订单。"
            + "他要是问这一单，就告诉他没有订单；要是问一般情况，按规则回答，不要拿没有订单当答案。";
    // 明确告诉模型"没有"，不返回空：空结果容易让它自己编一条规则
    static final String NO_RULE = "没有找到相关规则。请如实告诉乘客你不清楚，不要自己编。";

    private final long passengerId;
    private final TripQuery tripQuery;
    private final RuleBook ruleBook;
    private final RideDispatchProperties props;
    // 这一轮查到的规则，按查到的先后编号。回答里的 [1] 就是第一条
    private final List<RulePassage> found = new ArrayList<>();

    public AgentTools(long passengerId, TripQuery tripQuery, RuleBook ruleBook, RideDispatchProperties props) {
        this.passengerId = passengerId;
        this.tripQuery = tripQuery;
        this.ruleBook = ruleBook;
        this.props = props;
    }

    @Tool(name = "get_trip_progress",
            description = "查提问的乘客本人当前这一单的进度：订单状态、车牌车型颜色、司机还有多远、大约几分钟到。"
                    + "查不到家人、朋友等其他人的单")
    public String tripProgress() {
        return tripQuery.progress(passengerId).map(p -> OWNER + TripReplies.progress(p)).orElse(NO_ORDER);
    }

    @Tool(name = "get_cancel_fee",
            description = "算提问的乘客本人当前这一单现在取消要收多少钱，以及之后什么时候开始收。只计算，不会取消订单")
    public String cancelFee() {
        return tripQuery.cancelQuote(passengerId)
                .map(q -> OWNER + TripReplies.cancelFee(q, props)).orElse(NO_ORDER);
    }

    @Tool(name = "search_rules",
            description = "查规则原文。包括平台规则（取消费、车费、预约、派单、能带什么）"
                    + "和国家法规（事故赔偿、绕路甩客、司机资格、乘车安全、投诉、个人信息）。"
                    + "一次只查一件事，乘客问了几件就分几次查。问当前这一单现在取消收多少钱，用 get_cancel_fee")
    public String searchRules(@ToolParam(description = "要查的一件事，写成一句完整的问题，不要改变乘客的意思")
                              String question) {
        List<RulePassage> passages = ruleBook.search(question);
        if (passages.isEmpty()) return NO_RULE;
        StringBuilder sb = new StringBuilder();
        for (RulePassage p : passages) {
            // 分几次查，可能查到同一条：沿用原来的编号，不然同一条会有两个编号
            if (!found.contains(p)) found.add(p);
            sb.append('[').append(found.indexOf(p) + 1).append("]【").append(p.title()).append("】\n")
                    .append(p.text()).append('\n');
        }
        return sb.toString().strip();
    }

    // 不加 @Tool，模型看不到：给代码核对编号用
    List<RulePassage> found() {
        return List.copyOf(found);
    }
}