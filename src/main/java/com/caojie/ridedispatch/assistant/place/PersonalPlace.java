package com.caojie.ridedispatch.assistant.place;

import java.util.regex.Pattern;

// "回家""去公司""老地方"：乘客心里有具体地址，但系统没存，不能拿去高德搜：
// 高德真能搜出名字里带"公司""学校"的地方，乘客随手一点，车就派错了。
// 和 SelfLocation 是两个概念：那边指乘客此刻站的位置，这边指乘客常去、但没告诉过我们的地方。
// 以后做了常用地点，这里的说法可以换成查表，SelfLocation 不行
public final class PersonalPlace {

    // 整句只有"（回/去）（我/我们）家/公司……"才算；带了具体名称的（"小米公司""我家楼下的星巴克"）不算
    private static final Pattern PERSONAL = Pattern.compile(
            "^(回到|回|去|到)?((我|我们|咱|咱们)(的)?)?(家|公司|单位|学校|宿舍|老地方)(里|那里|那儿|那边)?$");

    private PersonalPlace() {}

    public static boolean matches(String words) {
        return words != null && PERSONAL.matcher(words.replaceAll("\\s", "")).matches();
    }
}
