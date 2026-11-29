package com.xiaomo.tts.autoinit;

/** Bounded startup policy, also verified with plain JVM unit tests. */
public final class InitPolicy {
    private InitPolicy() {}
    public static final int MAX_ATTEMPTS = 2;
    public static final long MAX_SYNTHESIS_WAIT_MS = 18000L;

    public static boolean shouldStart(boolean ready, boolean running, int attempts) {
        return !ready && !running && attempts < MAX_ATTEMPTS;
    }
}
