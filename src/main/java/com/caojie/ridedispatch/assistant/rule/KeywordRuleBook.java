package com.caojie.ridedispatch.assistant.rule;

import com.caojie.ridedispatch.assistant.fare.FareProperties;
import com.caojie.ridedispatch.config.RideDispatchProperties;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.Comparator;
import java.util.List;

// 临时实现，D10 换成向量检索后删掉。命中的关键词越多越靠前，最多返回两条。
// 数字都从配置里读，和真正收费、派单用的是同一份，规则不会和代码对不上
@Component
public class KeywordRuleBook implements RuleBook {

    private static final int TOP = 2;

    private record Rule(List<String> keywords, String text) {
        long score(String question) {
            return keywords.stream().filter(question::contains).count();
        }
    }

    private final List<Rule> rules;

    public KeywordRuleBook(RideDispatchProperties p, FareProperties f) {
        String cancelFee = num(p.cancellationFee());
        rules = List.of(
                new Rule(List.of("取消", "不坐", "反悔"),
                        "取消规则：司机接单前取消免费；接单后 " + p.freeCancellationMinutes() + " 分钟内取消免费，超过后收 "
                                + cancelFee + " 元；司机到达上车点后取消收 " + cancelFee + " 元；行程开始后不能取消。"),
                new Rule(List.of("没有司机", "没司机", "没人接", "自动取消"),
                        "没有司机接单：大约 " + p.dispatchGiveUpMinutes() + " 分钟还派不出去，订单会自动取消，不收费。"),
                new Rule(List.of("价", "多少钱", "车费", "起步", "怎么算"),
                        "计价规则：快车起步价 " + num(f.baseFare()) + " 元，含 " + num(f.baseKm()) + " 公里，超出部分每公里 "
                                + num(f.perKm()) + " 元；专车是快车的 " + num(f.premiumMultiplier()) + " 倍。下单前会显示预估价。"),
                new Rule(List.of("预约", "明天", "提前"),
                        "预约规则：目前只支持现在出发，暂不支持预约。"),
                new Rule(List.of("联系不上", "失联", "不动"),
                        "司机失联：司机大约 " + p.heartbeatTimeoutSeconds() / 60
                                + " 分钟没有上报位置，订单会由系统取消，不收费。"));
    }

    @Override
    public List<String> search(String question) {
        if (question == null) return List.of();
        return rules.stream()
                .filter(r -> r.score(question) > 0)
                .sorted(Comparator.comparingLong((Rule r) -> r.score(question)).reversed())
                .limit(TOP)
                .map(Rule::text)
                .toList();
    }

    private static String num(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }

    private static String num(double v) {
        return num(BigDecimal.valueOf(v));
    }
}