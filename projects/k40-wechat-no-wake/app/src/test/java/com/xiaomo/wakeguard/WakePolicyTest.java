package com.xiaomo.wakeguard;

import org.junit.Test;
import static org.junit.Assert.*;

public final class WakePolicyTest {
    @Test public void onlyWechatVoipIsInScope() {
        assertTrue(WakePolicy.isVoipComponent("com.tencent.mm.plugin.voip.ui.VideoActivity"));
        assertTrue(WakePolicy.isVoipComponent("com.tencent.mm.plugin.multitalk.ui.ChatActivity"));
        assertFalse(WakePolicy.isVoipComponent("com.tencent.mm.ui.LauncherUI"));
        assertFalse(WakePolicy.isVoipComponent("com.android.incallui.InCallActivity"));
    }
    @Test public void legacyScreenOnIsRemovedWithoutChangingOtherWindowFlags() {
        int flags = 0x00000080 | WakePolicy.FLAG_TURN_SCREEN_ON | 0x00000040;
        assertEquals(0x000000C0, WakePolicy.stripScreenOnFlag(flags));
    }
    @Test public void partialCpuWakeLockRemains() {
        assertEquals(1, WakePolicy.safeWakeLockFlags(1));
        assertEquals(1, WakePolicy.safeWakeLockFlags(1 | WakePolicy.ACQUIRE_CAUSES_WAKEUP));
    }
    @Test public void screenWakeLocksBecomeCpuOnlyButNotSilent() {
        assertEquals(1, WakePolicy.safeWakeLockFlags(6));
        assertEquals(1, WakePolicy.safeWakeLockFlags(10));
        assertEquals(1, WakePolicy.safeWakeLockFlags(26));
    }
    @Test public void nonVoipTagsDoNotMatch() {
        assertTrue(WakePolicy.isVoipWakeTag("MicroMsg.VoipAudio"));
        assertFalse(WakePolicy.isVoipWakeTag("WeChat push keepalive"));
    }
}
