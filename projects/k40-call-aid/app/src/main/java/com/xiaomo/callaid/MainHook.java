package com.xiaomo.callaid;

import android.app.Activity;
import android.content.Context;
import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * 仅作用于 com.android.incallui。
 * 来电全屏调用方式参考 CustoMIUIzer14（GPL-3.0）。
 * 接听按钮只有用户点击时才请求接听，原始滑动操作始终保留。
 */
public final class MainHook implements IXposedHookLoadPackage {
    private static final String TARGET = "com.android.incallui";

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lp) {
        if (!TARGET.equals(lp.packageName) || !TARGET.equals(lp.processName)) return;
        OneTapAnswer.hookActivityResume();
        try {
            Class<?> presenterClass = XposedHelpers.findClass(
                    "com.android.incallui.InCallPresenter", lp.classLoader);
            XposedBridge.hookAllMethods(presenterClass, "startUi", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    if (!isIncoming(param.args, 0) ||
                            Boolean.FALSE.equals(param.getResult())) return;
                    try {
                        Object presenter = param.thisObject;
                        Context context = contextOf(presenter);
                        OneTapAnswer.incoming(presenter);
                        if (context != null) Announcer.incoming(context, presenter);
                        if (showFullScreen(presenter)) {
                            Object notifier = field(presenter, "mStatusBarNotifier");
                            if (notifier != null) {
                                try { XposedHelpers.callMethod(notifier, "cancelInCall"); }
                                catch (Throwable ignored) {}
                            }
                        } else {
                            Logger.note("全屏方法不匹配，保留系统来电界面");
                        }
                    } catch (Throwable e) {
                        Logger.note("startUi 异常: " + e.getClass().getSimpleName());
                    }
                }
            });

            XposedBridge.hookAllMethods(presenterClass, "onStateChange", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        if (param.args == null || param.args.length < 2) return;
                        Object newState = param.args[1];
                        String state = newState != null ? newState.toString() : "";
                        // 只在明确离开来电状态时停止：不能对任意未知状态停止。
                        if ("INCOMING".equals(state)) {
                            OneTapAnswer.incoming(param.thisObject);
                            Context context = contextOf(param.thisObject);
                            if (context != null) Announcer.incoming(context, param.thisObject);
                        } else if ("INCALL".equals(state) ||
                                "NO_CALLS".equals(state) ||
                                "OUTGOING".equals(state) ||
                                "PENDING_OUTGOING".equals(state)) {
                            OneTapAnswer.ended();
                            Announcer.ended();
                        }
                    } catch (Throwable e) {
                        Logger.note("状态处理异常: " + e.getClass().getSimpleName());
                    }
                }
            });
            Logger.note("全屏、播报、点击接听模块已载入");
        } catch (Throwable e) {
            Logger.note("InCallPresenter 不兼容: " + e.getClass().getSimpleName());
        }
    }

    private static boolean showFullScreen(Object presenter) {
        try {
            XposedHelpers.callMethod(presenter, "showInCall", false, false);
            return true;
        } catch (Throwable ignored) {}
        try {
            XposedHelpers.callMethod(presenter, "showInCall", false);
            return true;
        } catch (Throwable ignored) {}
        return false;
    }

    private static boolean isIncoming(Object[] args, int index) {
        return args != null && args.length > index &&
                args[index] != null && "INCOMING".equals(args[index].toString());
    }

    private static Context contextOf(Object presenter) {
        Object value = field(presenter, "mContext");
        if (value instanceof Context) return (Context) value;
        try {
            Class<?> at = Class.forName("android.app.ActivityThread");
            Object app = XposedHelpers.callStaticMethod(at, "currentApplication");
            return app instanceof Context ? (Context) app : null;
        } catch (Throwable ignored) { return null; }
    }

    private static Object field(Object obj, String name) {
        try { return XposedHelpers.getObjectField(obj, name); }
        catch (Throwable ignored) { return null; }
    }
}
