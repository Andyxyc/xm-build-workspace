package com.xiaomo.tts.autoinit;

import android.content.Context;
import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Self-initializes the installed ChineseTtsTflite models on TTS service calls.
 * Runs only in the target TTS engine package, never in the phone or WeChat.
 * No persistent background service is started.
 */
public final class EngineHook implements IXposedHookLoadPackage {
    private static final String PACKAGE = "com.benjaminwan.chinesettstflite";
    private static final String SERVICE = PACKAGE + ".service.TtsService";
    private static final String MANAGER = PACKAGE + ".tts.TtsManager";
    private static final Object GUARD = new Object();

    private static volatile Object manager;
    private static volatile CountDownLatch loading;
    private static volatile boolean running;
    private static volatile boolean ready;
    private static int attempts;

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        if (!PACKAGE.equals(lpparam.packageName) ||
                !PACKAGE.equals(lpparam.processName)) return;
        try {
            Class<?> serviceClass = XposedHelpers.findClass(SERVICE, lpparam.classLoader);
            Class<?> managerClass = XposedHelpers.findClass(MANAGER, lpparam.classLoader);
            manager = XposedHelpers.getStaticObjectField(managerClass, "INSTANCE");

            // Engine availability checks happen before the first synthesis.
            XC_MethodHook warmup = new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    try { ensureStarted((Context) param.thisObject); }
                    catch (Throwable e) { note("语音预热异常: " + e.getClass().getSimpleName()); }
                }
            };
            XposedBridge.hookAllMethods(serviceClass, "onIsLanguageAvailable", warmup);
            XposedBridge.hookAllMethods(serviceClass, "onLoadLanguage", warmup);

            // Wait on the TTS synthesis thread (not the phone UI thread)
            // until the model has been prepared or timeout is reached.
            XposedBridge.hookAllMethods(serviceClass, "onSynthesizeText", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) {
                    try { prepareForSpeech((Context) param.thisObject); }
                    catch (Throwable e) { note("语音合成预检异常: " + e.getClass().getSimpleName()); }
                    // Original TtsService synthesizer still executes unchanged.
                }
            });
            note("已注入中文引擎服务自动初始化");
        } catch (Throwable e) {
            note("注入失败: " + e.getClass().getSimpleName());
        }
    }

    private static boolean isManagerReady() {
        if (ready) return true;
        Object target = manager;
        if (target == null) return false;
        for (String method : new String[]{"isReady", "getIsReady"}) {
            try {
                if (Boolean.TRUE.equals(XposedHelpers.callMethod(target, method))) {
                    ready = true;
                    return true;
                }
            } catch (Throwable ignored) { }
        }
        try {
            Object state = XposedHelpers.getObjectField(target, "readyState");
            if (state != null &&
                    Boolean.TRUE.equals(XposedHelpers.callMethod(state, "getValue"))) {
                ready = true;
                return true;
            }
        } catch (Throwable ignored) { }
        return false;
    }

    private static void ensureStarted(Context context) {
        if (context == null || isManagerReady()) return;
        synchronized (GUARD) {
            if (!InitPolicy.shouldStart(isManagerReady(), running, attempts)) return;
            running = true;
            attempts++;
            loading = new CountDownLatch(1);
        }

        final Context host = context.getApplicationContext() != null
                ? context.getApplicationContext() : context;
        Thread worker = new Thread(() -> {
            boolean success = false;
            try {
                XposedHelpers.callMethod(manager, "initModels", host);
                success = isManagerReady();
            } catch (Throwable e) {
                note("模型加载失败: " + e.getClass().getSimpleName());
            } finally {
                synchronized (GUARD) {
                    ready = success;
                    running = false;
                    CountDownLatch latch = loading;
                    if (latch != null) latch.countDown();
                }
                note(success ? "模型已自动加载" : "模型未就绪，保持原引擎处理方式");
            }
        }, "K40TtsModels");
        worker.setDaemon(true);
        try {
            worker.start();
        } catch (Throwable e) {
            synchronized (GUARD) {
                running = false;
                CountDownLatch latch = loading;
                if (latch != null) latch.countDown();
            }
            note("无法启动模型初始化线程");
        }
    }

    private static void prepareForSpeech(Context context) {
        if (isManagerReady()) return;
        ensureStarted(context);
        CountDownLatch latch = loading;
        if (latch == null) return;
        try {
            if (!latch.await(InitPolicy.MAX_SYNTHESIS_WAIT_MS, TimeUnit.MILLISECONDS))
                note("模型加载超时；交给原语音引擎处理");
            else if (!isManagerReady())
                note("模型加载未成功；将由原语音引擎报告错误");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            note("语音加载等待被中断");
        }
    }

    private static void note(String message) {
        try { XposedBridge.log("K40TtsInit: " + message); }
        catch (Throwable ignored) { }
    }
}
