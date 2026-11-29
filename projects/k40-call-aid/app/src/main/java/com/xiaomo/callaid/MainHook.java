package com.xiaomo.callaid;

import android.content.Context;
import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/** 只注入 MIUI 系统电话。失败时保留系统原来电流程。
 * 全屏 Hook 思路来自 MonwF/customiuizer，GPL-3.0。
 */
public final class MainHook implements IXposedHookLoadPackage {
    private static final String TARGET = "com.android.incallui";

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lp) {
        if (!TARGET.equals(lp.packageName) || !TARGET.equals(lp.processName)) return;
        try {
            Class<?> cl = XposedHelpers.findClass("com.android.incallui.InCallPresenter", lp.classLoader);
            XposedBridge.hookAllMethods(cl, "startUi", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        if (!isIncoming(param.args, 0)) return;
                        if (Boolean.FALSE.equals(param.getResult())) return;
                        Context context = findContext(param.thisObject);
                        if (context != null) Announcer.incoming(context, param.thisObject);
                        if (showFullScreen(param.thisObject)) {
                            Object notifier = getField(param.thisObject, "mStatusBarNotifier");
                            if (notifier != null) {
                                try { XposedHelpers.callMethod(notifier, "cancelInCall"); }
                                catch (Throwable ignored) { }
                            }
                        } else {
                            Logger.note("全屏方法不匹配，保留原界面");
                        }
                    } catch (Throwable e) {
                        Logger.note("来电处理异常: " + e.getClass().getSimpleName());
                    }
                }
            });
            try {
                XposedBridge.hookAllMethods(cl, "onStateChange", new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        try {
                            if (isIncoming(param.args, 1)) {
                                Context context = findContext(param.thisObject);
                                if (context != null) Announcer.incoming(context, param.thisObject);
                            } else if (param.args != null && param.args.length >= 2) {
                                Announcer.ended();
                            }
                        } catch (Throwable ignored) { }
                    }
                });
            } catch (Throwable e) {
                Logger.note("状态监听不可用，将依赖电话状态广播");
            }
            Logger.note("电话 Hook 已载入");
        } catch (Throwable e) {
            Logger.note("电话类不兼容: " + e.getClass().getSimpleName());
        }
    }

    private static boolean showFullScreen(Object presenter) {
        try {
            XposedHelpers.callMethod(presenter, "showInCall", false, false);
            return true;
        } catch (Throwable ignored) { }
        try {
            XposedHelpers.callMethod(presenter, "showInCall", false);
            return true;
        } catch (Throwable ignored) { }
        return false;
    }

    private static boolean isIncoming(Object[] args, int index) {
        return args != null && args.length > index && args[index] != null
                && "INCOMING".equals(args[index].toString());
    }

    private static Context findContext(Object presenter) {
        Object value = getField(presenter, "mContext");
        return value instanceof Context ? (Context) value : null;
    }

    private static Object getField(Object target, String field) {
        try { return XposedHelpers.getObjectField(target, field); }
        catch (Throwable ignored) { return null; }
    }
}
