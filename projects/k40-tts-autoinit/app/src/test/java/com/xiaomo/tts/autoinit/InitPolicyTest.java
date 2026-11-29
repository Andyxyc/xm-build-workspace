package com.xiaomo.tts.autoinit;

import org.junit.Test;
import static org.junit.Assert.*;

public final class InitPolicyTest {
    @Test public void initializeOnColdStart() {
        assertTrue(InitPolicy.shouldStart(false, false, 0));
    }
    @Test public void doNotDuplicateActiveInitialization() {
        assertFalse(InitPolicy.shouldStart(false, true, 0));
        assertFalse(InitPolicy.shouldStart(true, false, 0));
    }
    @Test public void stopAfterBoundedRetry() {
        assertTrue(InitPolicy.shouldStart(false, false, 1));
        assertFalse(InitPolicy.shouldStart(false, false, 2));
    }
    @Test public void boundedWaitForSpeech() {
        assertTrue(InitPolicy.MAX_SYNTHESIS_WAIT_MS > 0L);
        assertTrue(InitPolicy.MAX_SYNTHESIS_WAIT_MS <= 20000L);
    }
}
