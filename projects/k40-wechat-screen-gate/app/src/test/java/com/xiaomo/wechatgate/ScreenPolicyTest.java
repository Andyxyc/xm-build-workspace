package com.xiaomo.wechatgate;

import org.junit.Test;
import static org.junit.Assert.*;

public final class ScreenPolicyTest {
    @Test public void blackScreenNeverPermitsAutomaticAnswer() {
        assertTrue(ScreenPolicy.shouldHold(false));
        assertFalse(ScreenPolicy.mayResume(true, false, 5000));
    }
    @Test public void powerOnReleasesOnlyExistingHold() {
        assertTrue(ScreenPolicy.mayResume(true, true, 5000));
        assertFalse(ScreenPolicy.mayResume(false, true, 5000));
    }
    @Test public void staleCallNeverResumes() {
        assertFalse(ScreenPolicy.mayResume(true, true, ScreenPolicy.MAX_HOLD_MS + 1));
        assertFalse(ScreenPolicy.mayResume(true, true, -1));
    }
    @Test public void exactAnswerLabelsOnly() {
        assertTrue(ScreenPolicy.isAcceptLabel("接听"));
        assertTrue(ScreenPolicy.isAcceptLabel("接听视频"));
        assertTrue(ScreenPolicy.isAcceptLabel("接听语音"));
        assertFalse(ScreenPolicy.isAcceptLabel("接听来电后当前通话将被挂断"));
        assertFalse(ScreenPolicy.isAcceptLabel("拒绝"));
        assertFalse(ScreenPolicy.isAcceptLabel("扬声器"));
    }
}
