package com.xiaomo.wechatgate;

import android.accessibilityservice.AccessibilityService;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.Display;
import android.view.accessibility.AccessibilityNodeInfo;
import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;
import java.lang.ref.WeakReference;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 鉴于银杏 v2.5.1 已存在原生自动接听及动态延时，此补丁不接管延时，
 * 只拦截它在息屏时执行的原始来电处理。
 *
 * 与用户上传的 v2.5.1 APK 中的 qw0.c / qw0.o / qw0.e 方法签名匹配。
 * 所有未知版本或类签名不匹配时，直接停止注入，不接触系统电话。
 */
public final class YinxingGate implements IXposedHookLoadPackage {
    private static final String TARGET = "com.yinxing.launcher";
    private static final String WECHAT = "com.tencent.mm";
    private static final String ACCESS = "com.google.android.accessibility.selecttospeak.SelectToSpeakService";
    private static final String ENGINE = "qw0";

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final AtomicBoolean PENDING = new AtomicBoolean(false);
    private static volatile WeakReference<Object> coordinator = new WeakReference<>(null);
    private static volatile WeakReference<Context> hostRef = new WeakReference<>(null);
    private static volatile long heldAt;
    private static volatile long lastRunAt;
    private static volatile boolean receiverRegistered;

    private static final BroadcastReceiver SCREEN_RECEIVER = new BroadcastReceiver() {
        @Override public void onReceive(Context ctx, Intent intent) {
            if (intent == null) return;
            String action = intent.getAction();
            if (Intent.ACTION_SCREEN_ON.equals(action) ||
                    Intent.ACTION_USER_PRESENT.equals(action)) {
                maybeResume(250);
                maybeResume(900);
            }
        }
    };

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lp) {
        if (!TARGET.equals(lp.packageName) || lp.processName == null ||
                !lp.processName.startsWith(TARGET)) return;
        try {
            Class<?> engine = XposedHelpers.findClass(ENGINE, lp.classLoader);
            Class<?> accessibility = XposedHelpers.findClass(ACCESS, lp.classLoader);
            if (!hasExactApi(engine)) {
                note("银杏版本的自动接听接口不匹配，未启用门控");
                return;
            }

            XposedBridge.hookAllMethods(accessibility, "onServiceConnected",
                    new XC_MethodHook() {
                        @Override protected void afterHookedMethod(MethodHookParam p) {
                            if (p.thisObject instanceof AccessibilityService) {
                                Context host = (Context) p.thisObject;
                                hostRef = new WeakReference<>(host);
                                registerScreenReceiver(host);
                            }
                        }
                    });

            XposedBridge.hookAllMethods(accessibility, "onAccessibilityEvent",
                    new XC_MethodHook() {
                        @Override protected void afterHookedMethod(MethodHookParam p) {
                            if (PENDING.get() && isScreenOn(hostRef.get())) maybeResume(80);
                        }
                    });

            // o(): 原引擎从通知和无障碍节点中核验来电、计算延时、
            // 调用原生接听动作。息屏时不让它执行，保留原通知/铃声。
            XposedBridge.hookAllMethods(engine, "o", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    if (p.args != null && p.args.length != 0) return;
                    Context host = hostRef.get();
                    if (isScreenOn(host)) {
                        if (PENDING.compareAndSet(true, false)) note("屏幕已亮，交还原接听程序");
                        return;
                    }
                    coordinator = new WeakReference<>(p.thisObject);
                    if (!PENDING.get()) heldAt = SystemClock.elapsedRealtime();
                    PENDING.set(true);
                    // void return: skip only this screen-off processing invocation.
                    p.setResult(null);
                }
            });

            // e(): 银杏专用的按钮/手势点击器；防止其它回调绕过 o()。
            XposedBridge.hookAllMethods(engine, "e", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    if (p.args == null || p.args.length != 4 ||
                            !(p.args[0] instanceof AccessibilityNodeInfo)) return;
                    AccessibilityNodeInfo target = (AccessibilityNodeInfo) p.args[0];
                    if (!isWeChatAccept(target)) return;
                    Context host = hostRef.get();
                    if (isScreenOn(host)) return;
                    coordinator = new WeakReference<>(p.thisObject);
                    if (!PENDING.get()) heldAt = SystemClock.elapsedRealtime();
                    PENDING.set(true);
                    // Real Boolean failure, never report a false success to original engine.
                    p.setResult(false);
                    note("息屏：阻止微信接听点击");
                }
            });

            note("已启用银杏 2.5.1 微信亮屏接听门控，原延时保持不变");
        } catch (Throwable e) {
            note("没有成功匹配银杏原始接听类: " + e.getClass().getSimpleName());
        }
    }

    private static boolean hasExactApi(Class<?> cls) {
        try {
            cls.getDeclaredMethod("o");
            for (java.lang.reflect.Method method : cls.getDeclaredMethods()) {
                if (!"e".equals(method.getName())) continue;
                Class<?>[] p = method.getParameterTypes();
                if (p.length == 4 &&
                        AccessibilityNodeInfo.class.isAssignableFrom(p[0]) &&
                        p[1] == java.util.Set.class &&
                        p[2] == String.class &&
                        p[3] == boolean.class &&
                        method.getReturnType() == boolean.class) return true;
            }
        } catch (Throwable ignored) { }
        return false;
    }

    private static boolean isScreenOn(Context host) {
        if (host == null) return false; // fail closed until context is available
        try {
            PowerManager pm = (PowerManager) host.getSystemService(Context.POWER_SERVICE);
            if (pm == null || !pm.isInteractive()) return false;
            Display display = ((android.view.WindowManager) host.getSystemService(
                    Context.WINDOW_SERVICE)).getDefaultDisplay();
            return display != null && display.getState() == Display.STATE_ON;
        } catch (Throwable e) {
            return false;
        }
    }

    private static void registerScreenReceiver(Context host) {
        if (receiverRegistered) return;
        try {
            IntentFilter filter = new IntentFilter();
            filter.addAction(Intent.ACTION_SCREEN_ON);
            filter.addAction(Intent.ACTION_USER_PRESENT);
            host.getApplicationContext().registerReceiver(SCREEN_RECEIVER, filter);
            receiverRegistered = true;
        } catch (Throwable e) {
            note("屏幕监听注册失败：" + e.getClass().getSimpleName());
        }
    }

    private static void maybeResume(long delay) {
        if (!PENDING.get()) return;
        MAIN.postDelayed(() -> {
            if (!PENDING.get()) return;
            Context host = hostRef.get();
            long now = SystemClock.elapsedRealtime();
            if (!ScreenPolicy.mayResume(true, isScreenOn(host), now - heldAt)) {
                if (now - heldAt > ScreenPolicy.MAX_HOLD_MS) {
                    PENDING.set(false);
                    note("已过期的来电暂缓请求已清除");
                }
                return;
            }
            // 防止广播和无障碍事件并发重复执行。
            if (now - lastRunAt < 700) return;
            Object engine = coordinator.get();
            if (engine == null) {
                PENDING.set(false);
                return;
            }
            lastRunAt = now;
            if (!PENDING.compareAndSet(true, false)) return;
            try {
                // 仍由银杏自己核验：来电是否存在、原计时是否满足、
                // 按钮是否正确、是否已经挂断。这里不直接点击任何坐标。
                XposedHelpers.callMethod(engine, "o");
                note("屏幕已亮，重新触发银杏原来电检查");
            } catch (Throwable e) {
                note("重新检查失败: " + e.getClass().getSimpleName());
            }
        }, delay);
    }

    private static boolean isWeChatAccept(AccessibilityNodeInfo node) {
        try {
            if (!WECHAT.contentEquals(node.getPackageName())) return false;
            if (ScreenPolicy.isAcceptLabel(string(node.getText())) ||
                    ScreenPolicy.isAcceptLabel(string(node.getContentDescription()))) return true;
            int n = Math.min(node.getChildCount(), 10);
            for (int i = 0; i < n; i++) {
                AccessibilityNodeInfo child = node.getChild(i);
                if (child != null && WECHAT.contentEquals(child.getPackageName()) &&
                        (ScreenPolicy.isAcceptLabel(string(child.getText())) ||
                         ScreenPolicy.isAcceptLabel(string(child.getContentDescription()))))
                    return true;
            }
        } catch (Throwable ignored) {}
        return false;
    }

    private static String string(CharSequence text) {
        return text == null ? null : text.toString();
    }

    private static void note(String line) {
        try { XposedBridge.log("YinxingScreenGate: " + line); }
        catch (Throwable ignored) {}
    }
}
