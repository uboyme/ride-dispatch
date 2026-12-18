package com.caojie.ridedispatch.assistant.place;

import java.util.regex.Pattern;

// "我这里""当前位置"这类说法指的是乘客自己所在的位置，不是地名，不能拿去高德搜：
// 高德真能搜出名字里带"我这里"的地方，乘客随手一点，车就派错了。
// 提示词里已经要求模型对这类说法填空，但模型有随机性（评测 + 线上 8 次错 5 次），所以代码再挡一道
public final class SelfLocation {

    // 整句只是"指代自己位置"的说法才算；"西单这边"带了地名，不算
    private static final Pattern SELF = Pattern.compile(
            "^(我)?(这里|这儿|这边|这|那里|当前位置|现在的位置|我的位置|所在位置|定位(的位置)?)$");

    private SelfLocation() {}

    public static boolean matches(String words) {
        return words != null && SELF.matcher(words.replaceAll("\\s", "")).matches();
    }
}
