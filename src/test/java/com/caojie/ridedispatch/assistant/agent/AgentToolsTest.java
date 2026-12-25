package com.caojie.ridedispatch.assistant.agent;

import com.caojie.ridedispatch.assistant.rule.RuleBook;
import com.caojie.ridedispatch.assistant.trip.CancelQuote;
import com.caojie.ridedispatch.assistant.trip.TripQuery;
import com.caojie.ridedispatch.config.RideDispatchProperties;
import com.caojie.ridedispatch.enums.OrderStatus;
import org.junit.jupiter.api.Test;
import org.springframework.ai.support.ToolCallbacks;
import org.springframework.ai.tool.ToolCallback;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AgentToolsTest {

    private static final long PASSENGER = 1L;

    private final TripQuery tripQuery = mock(TripQuery.class);
    private final RuleBook ruleBook = mock(RuleBook.class);
    private final ToolCallback[] tools = ToolCallbacks.from(new AgentTools(PASSENGER, tripQuery, ruleBook, props()));

    private static RideDispatchProperties props() {
        RideDispatchProperties p = mock(RideDispatchProperties.class);
        when(p.freeCancellationMinutes()).thenReturn(3L);
        when(p.cancellationFee()).thenReturn(new BigDecimal("5.00"));
        return p;
    }

    private ToolCallback tool(String name) {
        return Arrays.stream(tools).filter(t -> t.getToolDefinition().name().equals(name)).findFirst().orElseThrow();
    }

    @Test
    void onlyTheseThreeReadOnlyTools() {
        // 名单写死：以后谁加了新工具，这个测试会红，提醒他先想清楚有没有副作用
        assertThat(tools).extracting(t -> t.getToolDefinition().name())
                .containsExactlyInAnyOrder("get_trip_progress", "get_cancel_fee", "search_rules");
    }

    @Test
    void modelCannotChooseWhoseOrder() {
        when(tripQuery.progress(anyLong())).thenReturn(Optional.empty());

        // 模型被骗，硬塞了别人的乘客 id 和订单号：直接被忽略，查的还是当前乘客
        tool("get_trip_progress").call("{\"passengerId\": 2, \"orderId\": 2000003}");

        verify(tripQuery).progress(PASSENGER);
        verify(tripQuery, never()).progress(2L);
        assertThat(tools).allSatisfy(t -> assertThat(t.getToolDefinition().inputSchema())
                .doesNotContainIgnoringCase("passenger").doesNotContainIgnoringCase("order"));
    }

    @Test
    void cancelFeeOnlyReportsPrice() {
        when(tripQuery.cancelQuote(PASSENGER)).thenReturn(Optional.of(new CancelQuote(
                100L, OrderStatus.ARRIVED, true, new BigDecimal("5.00"), "国贸", "望京")));
        assertThat(tool("get_cancel_fee").call("{}")).contains("收 5 元").doesNotContain("确定要取消吗");
    }

    @Test
    void emptyResultsAreSpelledOut() {
        when(tripQuery.progress(PASSENGER)).thenReturn(Optional.empty());
        when(ruleBook.search(anyString())).thenReturn(List.of());
        assertThat(tool("get_trip_progress").call("{}")).contains("没有进行中的订单");
        assertThat(tool("search_rules").call("{\"question\": \"能带宠物吗\"}")).contains("没有找到相关规则");
    }

    @Test
    void freeNowAlsoSaysWhenItStartsToCost() {
        when(tripQuery.cancelQuote(PASSENGER)).thenReturn(Optional.of(new CancelQuote(
                100L, OrderStatus.ACCEPTED, true, BigDecimal.ZERO, "国贸", "望京")));
        assertThat(tool("get_cancel_fee").call("{}"))
                .contains("现在取消不收费", "满 3 分钟", "收 5 元").contains(AgentTools.OWNER);
    }

    @Test
    void waitingForADriverHasNoFutureFeeToMention() {
        when(tripQuery.cancelQuote(PASSENGER)).thenReturn(Optional.of(new CancelQuote(
                100L, OrderStatus.PENDING_DISPATCH, true, BigDecimal.ZERO, "国贸", "望京")));
        assertThat(tool("get_cancel_fee").call("{}")).contains("现在取消不收费").doesNotContain("5 元");
    }
}
