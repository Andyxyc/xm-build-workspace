package com.xiaomo.k40volume;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.AudioManager;
import java.util.TimeZone;

/**
 * Single-shot audio adjustment when a configured alarm fires.
 * No service, hourly poll, internet or change to ringer/silent/DND mode.
 */
public final class AlarmReceiver extends BroadcastReceiver {
    private static final int[] STREAMS = {
            AudioManager.STREAM_RING,
            AudioManager.STREAM_MUSIC,
            AudioManager.STREAM_NOTIFICATION
    };
    private static final long MAX_LATE_MILLIS = 5 * 60 * 1000L;

    @Override public void onReceive(Context context, Intent intent) {
        if (intent == null || !AlarmPlan.enabled(context)) return;
        int slot = intent.getIntExtra("slot", -1);
        if (slot != 401 && slot != 700) return;
        long scheduled = intent.getLongExtra("scheduled", 0);
        long now = System.currentTimeMillis();

        try {
            // Do not unexpectedly override a manual volume change hours later.
            if (scheduled <= 0 || now < scheduled - 3000 ||
                    now - scheduled > MAX_LATE_MILLIS) {
                save(context, "已跳过延迟/无效定时：" + slot);
                return;
            }
            String key = "last" + slot;
            SharedPreferences prefs = AlarmPlan.prefs(context);
            String today = ScheduleMath.dayStamp(scheduled, TimeZone.getDefault());
            if (today.equals(prefs.getString(key, ""))) return;
            // Mark before modifying: never re-enforce during the same day.
            if (!prefs.edit().putString(key, today).commit()) {
                save(context, "无法写入时间回执，本次未更改音量");
                return;
            }

            AudioManager audio = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
            if (audio == null) {
                save(context, "AudioManager 不可用，音量未修改");
                return;
            }
            int success = 0;
            for (int stream : STREAMS) {
                try {
                    int min = android.os.Build.VERSION.SDK_INT >= 28
                            ? audio.getStreamMinVolume(stream) : 0;
                    int max = audio.getStreamMaxVolume(stream);
                    int target = VolumeMath.thirtyPercent(min, max);
                    if (audio.getStreamVolume(stream) != target)
                        audio.setStreamVolume(stream, target, 0);
                    if (audio.getStreamVolume(stream) == target) success++;
                } catch (SecurityException e) {
                    // Avoid privileged workarounds; record the partial result.
                } catch (RuntimeException e) {
                    // A vendor ROM may reject individual streams.
                }
            }
            save(context, String.format(java.util.Locale.US,
                    "%02d:%02d 已完成 %d/3 项（目标约30%%）",
                    slot / 100, slot % 100, success));
        } finally {
            try {
                AlarmPlan.scheduleOne(context, slot / 100, slot % 100, slot);
            } catch (RuntimeException e) {
                save(context, "次日预约失败：" + e.getClass().getSimpleName());
            }
        }
    }

    private static void save(Context c, String text) {
        AlarmPlan.prefs(c).edit().putString("lastResult", text).apply();
    }
}
