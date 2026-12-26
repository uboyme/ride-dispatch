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
        sb.append(quote(userText));
        return sb.toString();
    }

    // 乘客原话先去掉尖括号，再放进边界标签里（见 neutralize）。凡是把原话发给模型的地方都用它
    public static String quote(String userText) {
        return OPEN + "\n" + neutralize(userText) + "\n" + CLOSE;
    }

    // public：模型有时把这行原样抄回来，AssistantService 用同样的写法认出来
    public static String describe(Place p) {
        return p == null ? "（未定）" : p.name() + "（" + p.district() + "）";
    }

    // 原话里的尖括号一律换成圆括号（半角、全角都换），乘客就写不出任何"标签"，没法伪造对话状态。
    // 以前是删掉完整的 <乘客原话>，有两个漏洞：<对话状态> 没删；"</乘客</乘客原话>原话>" 删掉中间一段后，
    // 剩下的正好拼回一个完整的结束标签。换字符而不是删字符串：换完的结果里不可能再出现尖括号，怎么拼都拼不出来。
    // 这只能降低注入的成功率，挡不住注入本身；真正的防线是模型没有任何有副作用的能力
    // （下单靠确认卡、价格靠代码、地点靠高德）
    static String neutralize(String text) {
        StringBuilder sb = new StringBuilder(text.length());
        for (char c : text.toCharArray()) {
            sb.append(switch (c) {
                case '<', '＜', '〈' -> '(';
                case '>', '＞', '〉' -> ')';
                default -> c;
            });
        }
        return sb.toString();
    }
}
