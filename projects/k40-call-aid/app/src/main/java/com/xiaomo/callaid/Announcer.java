package com.xiaomo.callaid;

import android.content.Context;
import android.content.BroadcastReceiver;
import android.content.Intent;
import android.content.IntentFilter;
import android.telephony.TelephonyManager;
import android.media.AudioAttributes;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import java.util.Locale;

/** 来电时播报通讯录备注，通话状态离开响铃后停止。 */
final class Announcer {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final int MAX_TIMES = 10;
    private static final long REPEAT_MS = 5500;
    private static TextToSpeech tts;
    private static boolean ttsReady;
    private static boolean ringing;
    private static String sentence = "";
    private static int count;
    private static int generation;
    private static boolean receiverRegistered;

    private static final BroadcastReceiver STATE_RECEIVER = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (intent == null) return;
            String state = intent.getStringExtra(TelephonyManager.EXTRA_STATE);
            if (TelephonyManager.EXTRA_STATE_IDLE.equals(state)
                    || TelephonyManager.EXTRA_STATE_OFFHOOK.equals(state)) ended();
        }
    };

    private Announcer() {}

    static void incoming(Context context, Object presenter) {
        if (context == null) return;
        MAIN.post(() -> {
            if (ringing) return;
            ringing = true;
            registerStateReceiver(context);
            count = 0;
            int mine = ++generation;
            String number = CallDetails.incomingNumber(presenter);
            String name = CallDetails.contactName(context, number);
            sentence = Phrase.forCaller(name, number != null);
            if (tts == null) {
                Context app = context.getApplicationContext();
                ttsReady = false;
                try {
                    tts = new TextToSpeech(app != null ? app : context, status -> {
                        if (status != TextToSpeech.SUCCESS) return;
                        ttsReady = true;
                        try {
                            tts.setLanguage(Locale.SIMPLIFIED_CHINESE);
                            tts.setAudioAttributes(new AudioAttributes.Builder()
                                    .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build());
                        } catch (Throwable ignored) { }
                        if (ringing) speak(generation);
                    });
                } catch (Throwable e) {
                    Logger.note("TTS 不可用: " + e.getClass().getSimpleName());
                    tts = null;
                }
            } else if (ttsReady) {
                speak(mine);
            }
        });
    }

    private static void registerStateReceiver(Context context) {
        if (receiverRegistered) return;
        try {
            Context app = context.getApplicationContext();
            if (app == null) app = context;
            app.registerReceiver(STATE_RECEIVER,
                    new IntentFilter(TelephonyManager.ACTION_PHONE_STATE_CHANGED));
            receiverRegistered = true;
        } catch (Throwable e) {
            Logger.note("来电状态广播注册失败: " + e.getClass().getSimpleName());
        }
    }

    static void ended() {
        MAIN.post(() -> {
            ringing = false;
            ++generation;
            sentence = "";
            count = 0;
            if (tts != null) {
                try { tts.stop(); } catch (Throwable ignored) { }
            }
        });
    }

    private static void speak(int mine) {
        if (!ringing || !ttsReady || tts == null
                || mine != generation || count >= MAX_TIMES) return;
        try {
            tts.speak(sentence, TextToSpeech.QUEUE_FLUSH, new Bundle(),
                    "incoming-" + mine + "-" + count);
            ++count;
            MAIN.postDelayed(() -> speak(mine), REPEAT_MS);
        } catch (Throwable e) {
            Logger.note("播报失败: " + e.getClass().getSimpleName());
        }
    }
}
