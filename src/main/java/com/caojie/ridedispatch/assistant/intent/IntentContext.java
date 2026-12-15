package com.caojie.ridedispatch.assistant.intent;

import com.caojie.ridedispatch.assistant.amap.Place;
import com.caojie.ridedispatch.assistant.session.Session;
import com.caojie.ridedispatch.assistant.session.Slot;

// 发给模型的上下文在这里集中拼装：给什么、不给什么，只看这一个类
public final class IntentContext {

    private static final String OPEN = "<乘客原话>";
    private static final String CLOSE = "</乘客原话>";

    private IntentContext() {}

    public static String render(Session s, String userText) {
        StringBuilder sb = new StringBuilder("<对话状态>\n");
        sb.append("已确定的出发地：").append(describe(s.from())).append('\n');
        sb.append("已确定的目的地：").append(describe(s.to())).append('\n');
        if (s.asking() != null) {
            sb.append("助手刚问的问题：").append(s.asking() == Slot.FROM ? "从哪里出发？" : "要去哪里？").append('\n');
        }
        if (s.choosingFor() != null) {
            sb.append("等乘客选择的").append(s.choosingFor() == Slot.FROM ? "出发地" : "目的地").append("候选：\n");
            for (int i = 0; i < s.choices().size(); i++) {
                sb.append("  ").append(i).append(". ").append(describe(s.choices().get(i))).append('\n');
            }
        }
        sb.append("</对话状态>\n");
        // 去掉原话里伪造的边界标签，防止它冒充"对话状态"。这只能降低简单攻击的成功率，挡不住注入本身；
        // 真正的防线是模型没有任何有副作用的能力（下单靠确认卡、价格靠代码、地点靠高德）
        String safe = userText.replace(OPEN, "").replace(CLOSE, "");
        sb.append(OPEN).append('\n').append(safe).append('\n').append(CLOSE);
        return sb.toString();
    }

    private static String describe(Place p) {
        return p == null ? "（未定）" : p.name() + "（" + p.district() + "）";
    }
}
