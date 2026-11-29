package com.xiaomo.callaid;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Handler;
import android.os.Looper;
import android.telephony.TelephonyManager;

/**
 * 由 InCallUI 状态触发的本机来电播报。
 * 优先读取通讯录备注，不上传、记录姓名或号码。
 */
final class Announcer {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ChineseTts VOICE = new ChineseTts();
    private static final int MAX_TIMES = 8;
    private static final long INTERVAL_MS = 6500;
    private static boolean ringing;
    private static boolean receiverRegistered;
    private static int generation;
    private static int count;
    private static String phrase = "";

    private static final BroadcastReceiver PHONE_STATE = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (intent == null) return;
            String state = intent.getStringExtra(TelephonyManager.EXTRA_STATE);
            if (TelephonyManager.EXTRA_STATE_IDLE.equals(state)
                    || TelephonyManager.EXTRA_STATE_OFFHOOK.equals(state)) ended();
        }
    };

    private Announcer() {}

    static void incoming(Context context, Object presenter) {
        if (context == null) {
            Logger.note("来电 Context 不可用");
            return;
        }
        Context host = context.getApplicationContext() != null
                ? context.getApplicationContext() : context;
        MAIN.post(() -> {
            String number = CallDetails.incomingNumber(presenter);
            String name = CallDetails.contactName(host, number);
            if (name.isEmpty()) name = CallDetails.existingDisplayName(presenter);
            String nextPhrase = Phrase.forCaller(name, number != null);

            if (ringing) {
                if (!nextPhrase.equals(phrase)) {
                    phrase = nextPhrase;
                    count = 0;
                    VOICE.stop();
                    if (VOICE.isReady()) speak(generation);
                }
                return;
            }
            ringing = true;
            phrase = nextPhrase;
            count = 0;
            int current = ++generation;
            registerStateReceiver(host);
            if (VOICE.isReady()) {
                speak(current);
            } else if (!VOICE.isScanning()) {
                VOICE.start(host, (status, ready) -> {
                    // 状态仅包含引擎信息，不输出通讯录备注或号码。
                    Logger.note(status);
                    if (ready && ringing) speak(generation);
                });
            }
        });
    }

    private static void registerStateReceiver(Context host) {
        if (receiverRegistered) return;
        try {
            host.registerReceiver(PHONE_STATE,
                    new IntentFilter(TelephonyManager.ACTION_PHONE_STATE_CHANGED));
            receiverRegistered = true;
        } catch (Throwable error) {
            Logger.note("电话状态广播注册失败: " + error.getClass().getSimpleName());
        }
    }

    static void ended() {
        MAIN.post(() -> {
            ringing = false;
            count = 0;
            phrase = "";
            generation++;
            VOICE.stop();
        });
    }

    private static void speak(int current) {
        if (!ringing || current != generation || count >= MAX_TIMES
                || !VOICE.isReady()) return;
        int step = count;
        if (!VOICE.speak(phrase, "incoming-" + current + "-" + step)) {
            Logger.note("TTS 播报请求失败");
            return;
        }
        count++;
        MAIN.postDelayed(() -> speak(current), INTERVAL_MS);
    }
}
