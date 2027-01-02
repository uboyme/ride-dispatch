package com.caojie.ridedispatch.assistant.rule;

import com.caojie.ridedispatch.assistant.fare.FareProperties;
import com.caojie.ridedispatch.config.RideDispatchProperties;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// 把规则里的 {{cancelFee}} 换成真正的数字。数字和收费、派单用的是同一份配置：
// 运营改了价格，规则跟着变，不会出现"规则写 5 元，实际收 8 元"
public final class RuleNumbers {

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{(\\w+)}}");

    private final Map<String, String> values = new HashMap<>();

    public RuleNumbers(RideDispatchProperties p, FareProperties f) {
        values.put("cancelFee", num(p.cancellationFee()));
        values.put("freeMinutes", String.valueOf(p.freeCancellationMinutes()));
        values.put("radiusKm", num(BigDecimal.valueOf(p.dispatchRadiusKm())));
        values.put("acceptSeconds", String.valueOf(p.acceptTimeoutSeconds()));
        values.put("giveUpMinutes", String.valueOf(p.dispatchGiveUpMinutes()));
        values.put("lostMinutes", String.valueOf(p.heartbeatTimeoutSeconds() / 60));
        values.put("traceDays", String.valueOf(p.traceRetentionDays()));

        BigDecimal baseKm = BigDecimal.valueOf(f.baseKm());
        BigDecimal tenKm = f.baseFare().add(f.perKm().multiply(BigDecimal.TEN.subtract(baseKm).max(BigDecimal.ZERO)));
        values.put("baseFare", num(f.baseFare()));
        values.put("baseKm", num(baseKm));
        values.put("perKm", num(f.perKm()));
        values.put("premium", num(f.premiumMultiplier()));
        values.put("premiumBase", num(f.baseFare().multiply(f.premiumMultiplier())));
        // 举例用的价格也现算，四舍五入到元，和确认卡上的预估价一个算法
        values.put("fare10km", tenKm.setScale(0, RoundingMode.HALF_UP).toPlainString());
        values.put("premium10km", tenKm.multiply(f.premiumMultiplier()).setScale(0, RoundingMode.HALF_UP).toPlainString());
    }

    // 占位符写错了直接报错，让应用起不来，而不是把 {{cancelFe}} 念给乘客听
    public String fill(String text) {
        return PLACEHOLDER.matcher(text).replaceAll(m -> {
            String value = values.get(m.group(1));
            if (value == null) throw new IllegalStateException("规则里有不认识的占位符 " + m.group());
            return Matcher.quoteReplacement(value);
        });
    }

    // 5.00 → "5"，2.30 → "2.3"
    private static String num(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }
}
