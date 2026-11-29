package com.xiaomo.wechatgate;

/**
 * 对既有接听决定只增加亮屏门控；不设置或重新计算原应用的等待秒数。
 */
public final class ScreenPolicy {
    public static final long MAX_HOLD_MS = 90000L;
    private ScreenPolicy() {}

    public static boolean shouldHold(boolean screenOn) {
        return !screenOn;
    }

    public static boolean mayResume(boolean pending, boolean screenOn,
                                    long elapsedSinceHold) {
        return pending && screenOn &&
                elapsedSinceHold >= 0 && elapsedSinceHold <= MAX_HOLD_MS;
    }

    public static boolean isAcceptLabel(String label) {
        if (label == null) return false;
        String value = label.trim();
        return value.equals("接听") ||
                value.equals("接听语音") ||
                value.equals("接听视频") ||
                value.equals("接听通话") ||
                value.equals("接通");
    }
}
