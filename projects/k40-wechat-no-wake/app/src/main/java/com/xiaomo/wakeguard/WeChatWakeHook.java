package com.xiaomo.wakeguard;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.os.PowerManager;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Prevent app-side automatic screen wake requests for WeChat VoIP only.
 *
 * This does not silence a notification, remove its full-screen PendingIntent,
 * stop incoming calls, disable user power button, or touch system_server.
 * If MIUI SystemUI independently wakes the display for a call notification,
 * Android app-scoped hooks cannot block that external wake.
 */
public final class WeChatWakeHook implements IXposedHookLoadPackage {
    private static final String PACKAGE = "com.tencent.mm";
    private static final AtomicInteger BLOCKED = new AtomicInteger();

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lp) {
        if (!PACKAGE.equals(lp.packageName)) return;
        hookActivityWake();
        hookWindowFlags();
        hookWindowManagerGlobal(lp.classLoader);
        hookWakeLock();
        log("模块已注入微信进程：" + lp.processName);
    }

    private static void hookActivityWake() {
        try {
            XposedBridge.hookAllMethods(Activity.class, "setTurnScreenOn",
                    new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) {
                    if (!(param.thisObject instanceof Activity) ||
                            param.args == null || param.args.length != 1 ||
                            !Boolean.TRUE.equals(param.args[0])) return;
                    Activity activity = (Activity) param.thisObject;
                    if (!WakePolicy.isVoipComponent(activity.getClass().getName())) return;
                    param.args[0] = false;
                    blocked("Activity.setTurnScreenOn");
                }
            });
        } catch (Throwable e) {
            log("Activity 设置屏幕唤醒 Hook 不可用：" + e.getClass().getSimpleName());
        }
    }

    private static void hookWindowFlags() {
        try {
            XposedBridge.hookAllMethods(Window.class, "setFlags", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) {
                    if (param.args == null || param.args.length != 2 ||
                            !(param.args[0] instanceof Integer) ||
                            !(param.args[1] instanceof Integer) ||
                            !(param.thisObject instanceof Window)) return;
                    int flags = (Integer) param.args[0];
                    if ((flags & WakePolicy.FLAG_TURN_SCREEN_ON) == 0) return;
                    Window w = (Window) param.thisObject;
                    if (!isVoipContext(w.getContext()) && !isVoipStack()) return;
                    param.args[0] = WakePolicy.stripScreenOnFlag(flags);
                    blocked("Window.setFlags");
                }
            });
        } catch (Throwable e) {
            log("Window flags Hook 不可用：" + e.getClass().getSimpleName());
        }
        try {
            XposedBridge.hookAllMethods(Window.class, "setAttributes", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) {
                    if (param.args == null || param.args.length != 1 ||
                            !(param.args[0] instanceof WindowManager.LayoutParams) ||
                            !(param.thisObject instanceof Window)) return;
                    WindowManager.LayoutParams attrs = (WindowManager.LayoutParams) param.args[0];
                    if ((attrs.flags & WakePolicy.FLAG_TURN_SCREEN_ON) == 0) return;
                    Window w = (Window) param.thisObject;
                    if (!isVoipContext(w.getContext()) && !isVoipStack()) return;
                    attrs.flags = WakePolicy.stripScreenOnFlag(attrs.flags);
                    blocked("Window.setAttributes");
                }
            });
        } catch (Throwable e) {
            log("Window attributes Hook 不可用：" + e.getClass().getSimpleName());
        }
    }

    private static void hookWindowManagerGlobal(ClassLoader loader) {
        // Window flags might come from the activity's theme/manifest without
        // Window.setFlags. Intercept the last app-side handoff to WindowManager.
        try {
            Class<?> global = XposedHelpers.findClass("android.view.WindowManagerGlobal",
                    View.class.getClassLoader());
            XC_MethodHook callback = new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) {
                    if (param.args == null || param.args.length < 2 ||
                            !(param.args[0] instanceof View) ||
                            !(param.args[1] instanceof WindowManager.LayoutParams)) return;
                    View view = (View) param.args[0];
                    WindowManager.LayoutParams attrs =
                            (WindowManager.LayoutParams) param.args[1];
                    if ((attrs.flags & WakePolicy.FLAG_TURN_SCREEN_ON) == 0) return;
                    if (!isVoipContext(view.getContext()) && !isVoipStack()) return;
                    attrs.flags = WakePolicy.stripScreenOnFlag(attrs.flags);
                    blocked("WindowManagerGlobal view");
                }
            };
            XposedBridge.hookAllMethods(global, "addView", callback);
            XposedBridge.hookAllMethods(global, "updateViewLayout", callback);
        } catch (Throwable e) {
            log("窗口上传 Hook 不可用：" + e.getClass().getSimpleName());
        }
    }

    private static void hookWakeLock() {
        try {
            XposedBridge.hookAllMethods(PowerManager.class, "newWakeLock",
                    new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) {
                    if (param.args == null || param.args.length != 2 ||
                            !(param.args[0] instanceof Integer)) return;
                    int flags = (Integer) param.args[0];
                    int safe = WakePolicy.safeWakeLockFlags(flags);
                    if (flags == safe) return;
                    String tag = param.args[1] instanceof String ?
                            (String) param.args[1] : "";
                    if (!WakePolicy.isVoipWakeTag(tag) && !isVoipStack()) return;
                    param.args[0] = safe;
                    blocked("VoIP WakeLock");
                }
            });
        } catch (Throwable e) {
            log("VoIP WakeLock Hook 不可用：" + e.getClass().getSimpleName());
        }
    }

    private static boolean isVoipContext(Context context) {
        for (int i = 0; context != null && i < 8; i++) {
            if (WakePolicy.isVoipComponent(context.getClass().getName())) return true;
            if (context instanceof ContextWrapper) {
                Context next = ((ContextWrapper) context).getBaseContext();
                if (next == context) break;
                context = next;
            } else break;
        }
        return false;
    }

    private static boolean isVoipStack() {
        for (StackTraceElement frame : Thread.currentThread().getStackTrace()) {
            if (WakePolicy.isVoipComponent(frame.getClassName())) return true;
        }
        return false;
    }

    private static void blocked(String source) {
        int count = BLOCKED.incrementAndGet();
        if (count <= 8 || count == 16 || count == 32) {
            log("已过滤一次微信来电屏幕唤醒请求（" + source + "），累计" + count);
        }
    }

    private static void log(String message) {
        try { XposedBridge.log("WeChatDarkRing: " + message); }
        catch (Throwable ignored) {}
    }
}
