package com.xiaomo.wakeguard;

import java.util.Locale;

/**
 * Scope-limited policy: only WeChat VoIP UI or VoIP stack may lose
 * a wake-the-display request. Existing partial CPU wakelocks remain intact.
 */
public final class WakePolicy {
    public static final int FLAG_TURN_SCREEN_ON = 0x00200000;
    public static final int ACQUIRE_CAUSES_WAKEUP = 0x10000000;
    private static final int LEVEL_MASK = 0x0000ffff;
    private static final int PARTIAL_WAKE_LOCK = 1;
    private static final int SCREEN_DIM_WAKE_LOCK = 6;
    private static final int SCREEN_BRIGHT_WAKE_LOCK = 10;
    private static final int FULL_WAKE_LOCK = 26;

    private WakePolicy() {}

    public static boolean isVoipComponent(String name) {
        if (name == null) return false;
        String cls = name.toLowerCase(Locale.ROOT);
        return cls.startsWith("com.tencent.mm.plugin.voip.") ||
                cls.startsWith("com.tencent.mm.plugin.multitalk.");
    }

    public static boolean isVoipWakeTag(String tag) {
        if (tag == null) return false;
        String lower = tag.toLowerCase(Locale.ROOT);
        return lower.contains("voip") || lower.contains("multitalk");
    }

    public static int stripScreenOnFlag(int flags) {
        return flags & ~FLAG_TURN_SCREEN_ON;
    }

    /** Leave audio/CPU PARTIAL_WAKE_LOCK intact and never inject a wake request. */
    public static int safeWakeLockFlags(int flags) {
        int result = flags & ~ACQUIRE_CAUSES_WAKEUP;
        switch (result & LEVEL_MASK) {
            case SCREEN_DIM_WAKE_LOCK:
            case SCREEN_BRIGHT_WAKE_LOCK:
            case FULL_WAKE_LOCK:
                return (result & ~LEVEL_MASK) | PARTIAL_WAKE_LOCK;
            default:
                return result;
        }
    }
}
