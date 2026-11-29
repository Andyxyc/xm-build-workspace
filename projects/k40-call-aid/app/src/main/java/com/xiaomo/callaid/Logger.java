package com.xiaomo.callaid;

import de.robv.android.xposed.XposedBridge;

final class Logger {
    private Logger() {}
    static void note(String msg) {
        try { XposedBridge.log("K40CallAid: " + msg); }
        catch (Throwable ignored) { }
    }
}
