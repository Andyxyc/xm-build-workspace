package com.xiaomo.callaid;

/** 本地生成播报文案；不输出号码或备注到日志。 */
public final class Phrase {
    private Phrase() {}

    public static String forCaller(String contactName, boolean hasNumber) {
        String name = sanitize(contactName);
        if (!name.isEmpty()) return name + "来电话了";
        return hasNumber ? "陌生号码来电话了" : "有电话打进来了";
    }

    public static String sanitize(String input) {
        if (input == null) return "";
        String s = input.replaceAll("[\\p{Cntrl}\\r\\n\\t]+", " ")
                .replaceAll("\\s+", " ").trim();
        if (s.length() > 30) s = s.substring(0, 30);
        return s;
    }
}
