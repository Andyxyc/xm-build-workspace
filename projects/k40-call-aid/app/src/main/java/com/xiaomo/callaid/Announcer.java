package com.xiaomo.callaid;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioAttributes;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.telephony.TelephonyManager;
import java.util.Locale;

/**
 * 来电姓名播报：优先通讯录备注，退回系统来电显示名。
 * 全程本地进行，不写入号码、姓名或录音。
 */
final class Announcer {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final int MAX_TIMES = 8;
    private static final long INTERVAL_MS = 6500;
    private static TextToSpeech tts;
    private static boolean ttsReady;
    private static boolean ringing;
    private static boolean receiverRegistered;
    private static int generation, count;
    private static String message = "";

    private static final BroadcastReceiver PHONE_STATE = new BroadcastReceiver() {
        @Override public void onReceive(Context ctx, Intent intent) {
            if (intent == null) return;
            String state = intent.getStringExtra(TelephonyManager.EXTRA_STATE);
            if (TelephonyManager.EXTRA_STATE_OFFHOOK.equals(state) ||
                    TelephonyManager.EXTRA_STATE_IDLE.equals(state)) ended();
        }
    };

    private Announcer() {}

    static void incoming(Context context, Object presenter) {
        if (context == null) {
            Logger.note("无法获取系统电话 Context");
            return;
        }
        Context host = context.getApplicationContext() != null
                ? context.getApplicationContext() : context;
        MAIN.post(() -> {
            String number = CallDetails.incomingNumber(presenter);
            String name = CallDetails.contactName(host, number);
            if (name.isEmpty()) name = CallDetails.existingDisplayName(presenter);
            String newMessage = Phrase.forCaller(name, number != null);
            // 来电生命周期已开始时，如果系统稍后获得备注，更新播报文本。
            if (ringing) {
                if (!newMessage.equals(message)) {
                    message = newMessage;
                    count = 0;
                    Logger.note(name.isEmpty() ? "来电备注未就绪" : "已获取来电显示名");
                    if (ttsReady) speak(generation);
                }
                return;
            }
            ringing = true;
            count = 0;
            message = newMessage;
            int mine = ++generation;
            registerStateReceiver(host);
            Logger.note(name.isEmpty() ? "正在尝试普通来电播报" : "已匹配来电联系人");
            if (tts == null) {
                initializeTts(host);
            } else if (ttsReady) {
                speak(mine);
            }
        });
    }

    private static void registerStateReceiver(Context host) {
        if (receiverRegistered) return;
        try {
            host.registerReceiver(PHONE_STATE,
                    new IntentFilter(TelephonyManager.ACTION_PHONE_STATE_CHANGED));
            receiverRegistered = true;
        } catch (Throwable e) {
            Logger.note("电话状态广播不可用: " + e.getClass().getSimpleName());
        }
    }

    private static void initializeTts(Context host) {
        try {
            ttsReady = false;
            tts = new TextToSpeech(host, status -> MAIN.post(() -> {
                if (status != TextToSpeech.SUCCESS || tts == null) {
                    Logger.note("TTS 引擎初始化失败，检查中文语音引擎");
                    ttsReady = false;
                    return;
                }
                try {
                    int lang = tts.setLanguage(Locale.SIMPLIFIED_CHINESE);
                    if (lang == TextToSpeech.LANG_MISSING_DATA ||
                            lang == TextToSpeech.LANG_NOT_SUPPORTED) {
                        Logger.note("系统 TTS 不支持简体中文，请安装中文语音包");
                        ttsReady = false;
                        return;
                    }
                    tts.setSpeechRate(0.92f);
                    tts.setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build());
                    tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                        @Override public void onStart(String id) {}
                        @Override public void onDone(String id) {}
                        @Override public void onError(String id) {
                            Logger.note("TTS 播放异常，检查铃声音量");
                        }
                    });
                    ttsReady = true;
                    Logger.note("TTS 中文引擎就绪");
                    if (ringing) speak(generation);
                } catch (Throwable e) {
                    ttsReady = false;
                    Logger.note("TTS 设置失败: " + e.getClass().getSimpleName());
                }
            }));
        } catch (Throwable e) {
            Logger.note("无法启动系统 TTS: " + e.getClass().getSimpleName());
            tts = null;
        }
    }

    static void ended() {
        MAIN.post(() -> {
            ringing = false;
            ++generation;
            count = 0;
            message = "";
            if (tts != null) {
                try { tts.stop(); }
                catch (Throwable ignored) {}
            }
        });
    }

    private static void speak(int mine) {
        if (!ringing || !ttsReady || tts == null ||
                mine != generation || count >= MAX_TIMES) return;
        try {
            int result = tts.speak(message, TextToSpeech.QUEUE_FLUSH,
                    new Bundle(), "incoming-" + mine + "-" + count);
            if (result != TextToSpeech.SUCCESS) {
                Logger.note("TTS 合成请求未成功");
                return;
            }
            count++;
            MAIN.postDelayed(() -> speak(mine), INTERVAL_MS);
        } catch (Throwable e) {
            Logger.note("播报处理失败: " + e.getClass().getSimpleName());
        }
    }
}
