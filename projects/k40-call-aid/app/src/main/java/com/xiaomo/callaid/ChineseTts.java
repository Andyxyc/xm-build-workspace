package com.xiaomo.callaid;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ResolveInfo;
import android.media.AudioAttributes;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** 独立的中文 TTS 引擎检测器；先试默认引擎，再试设备上其他引擎。 */
final class ChineseTts {
    interface Listener {
        void onStatus(String status, boolean available);
    }

    private static final int MAX_WAIT_MS = 9000;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ArrayList<String> engines = new ArrayList<>();
    private TextToSpeech tts;
    private Context host;
    private Listener listener;
    private boolean ready;
    private boolean scanning;
    private int index;
    private int generation;
    private String selected = "";
    private String status = "尚未检查语音服务";

    boolean isReady() { return ready && tts != null; }
    boolean isScanning() { return scanning; }
    String status() { return status; }
    String selectedEngine() { return selected; }

    void start(Context context, Listener target) {
        stopAndDispose();
        host = context.getApplicationContext() != null
                ? context.getApplicationContext() : context;
        listener = target;
        engines.clear();
        engines.add(null); // Android 当前默认引擎
        try {
            Intent query = new Intent(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE);
            List<ResolveInfo> entries = host.getPackageManager().queryIntentServices(query, 0);
            if (entries != null) {
                for (ResolveInfo entry : entries) {
                    if (entry.serviceInfo == null) continue;
                    String pkg = entry.serviceInfo.packageName;
                    if (pkg != null && !pkg.isEmpty() && !engines.contains(pkg))
                        engines.add(pkg);
                }
            }
        } catch (Throwable e) {
            Logger.note("检测 TTS 引擎列表失败: " + e.getClass().getSimpleName());
        }
        ready = false;
        scanning = true;
        selected = "";
        index = 0;
        next();
    }

    private void next() {
        if (!scanning) return;
        disposeCurrent();
        if (index >= engines.size()) {
            scanning = false;
            update("没有可用的中文语音引擎；请检查系统 TTS 设置或安装中文语音包", false);
            return;
        }
        final int attempt = ++generation;
        final String pkg = engines.get(index++);
        update("正在检查语音引擎 " + index + "/" + engines.size()
                + (pkg == null ? "（系统默认）" : "：" + pkg), false);
        try {
            TextToSpeech.OnInitListener callback =
                    code -> main.post(() -> onInit(attempt, code));
            tts = pkg == null ? new TextToSpeech(host, callback)
                    : new TextToSpeech(host, callback, pkg);
            main.postDelayed(() -> {
                if (scanning && generation == attempt && !ready) {
                    Logger.note("TTS 引擎初始化超时");
                    next();
                }
            }, MAX_WAIT_MS);
        } catch (Throwable e) {
            Logger.note("启动 TTS 失败: " + e.getClass().getSimpleName());
            next();
        }
    }

    private void onInit(int attempt, int result) {
        if (!scanning || attempt != generation) return;
        if (result != TextToSpeech.SUCCESS || tts == null) {
            next();
            return;
        }
        if (!configureChinese(tts)) {
            Logger.note("当前 TTS 不支持中文，继续检查其他引擎");
            next();
            return;
        }
        scanning = false;
        ready = true;
        try {
            String requested = engines.get(index - 1);
            selected = requested != null ? requested : tts.getDefaultEngine();
        } catch (Throwable ignored) {}
        if (selected == null || selected.isEmpty()) selected = "系统默认";
        tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override public void onStart(String utteranceId) {}
            @Override public void onDone(String utteranceId) {}
            @Override public void onError(String utteranceId) {
                main.post(() -> {
                    if (isReady()) update("语音引擎播放失败，请检查铃声音量", true);
                });
            }
        });
        update("中文语音已就绪（" + selected + "）", true);
    }

    private static boolean configureChinese(TextToSpeech engine) {
        boolean supported = false;
        for (Locale locale : new Locale[]{
                Locale.SIMPLIFIED_CHINESE, Locale.CHINA, Locale.CHINESE}) {
            try {
                int code = engine.setLanguage(locale);
                if (code >= TextToSpeech.LANG_AVAILABLE) {
                    supported = true;
                    break;
                }
            } catch (Throwable ignored) {}
        }
        // 某些 OEM TTS 引擎只暴露 voice 条目，并不正确回应 setLanguage。
        try {
            Set<Voice> all = engine.getVoices();
            if (all != null && !all.isEmpty()) {
                ArrayList<Voice> chinese = new ArrayList<>();
                for (Voice voice : all) {
                    if (voice.getLocale() != null
                            && "zh".equalsIgnoreCase(voice.getLocale().getLanguage())) {
                        chinese.add(voice);
                    }
                }
                chinese.sort(Comparator.comparing(Voice::isNetworkConnectionRequired));
                if (!chinese.isEmpty() && engine.setVoice(chinese.get(0)) == TextToSpeech.SUCCESS)
                    supported = true;
            }
        } catch (Throwable ignored) {}
        if (!supported) return false;
        try {
            engine.setSpeechRate(0.92f);
            engine.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build());
        } catch (Throwable ignored) {}
        return true;
    }

    boolean speak(String phrase, String utteranceId) {
        if (!isReady() || phrase == null || phrase.isEmpty()) return false;
        try {
            return tts.speak(phrase, TextToSpeech.QUEUE_FLUSH,
                    new Bundle(), utteranceId) == TextToSpeech.SUCCESS;
        } catch (Throwable e) {
            Logger.note("TTS speak 异常: " + e.getClass().getSimpleName());
            return false;
        }
    }

    void stop() {
        if (tts != null) {
            try { tts.stop(); } catch (Throwable ignored) {}
        }
    }

    void shutdown() { stopAndDispose(); }

    private void stopAndDispose() {
        scanning = false;
        ready = false;
        generation++;
        disposeCurrent();
    }

    private void disposeCurrent() {
        TextToSpeech old = tts;
        tts = null;
        if (old != null) {
            try { old.stop(); old.shutdown(); } catch (Throwable ignored) {}
        }
    }

    private void update(String nextStatus, boolean available) {
        status = nextStatus;
        if (listener != null) listener.onStatus(nextStatus, available);
    }
}
