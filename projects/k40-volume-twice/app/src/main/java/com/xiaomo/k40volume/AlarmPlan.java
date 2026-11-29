package com.xiaomo.k40volume;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import java.util.TimeZone;

/** Two RTC_WAKEUP exact alarms, manually rescheduled one day at a time. */
final class AlarmPlan {
    static final String STORE = "k40_volume_schedule";
    static final String ENABLED = "enabled";
    private static final int[][] TIMES = {{4, 1, 401}, {7, 0, 700}};

    private AlarmPlan() {}

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(STORE, Context.MODE_PRIVATE);
    }

    static boolean enabled(Context c) {
        return prefs(c).getBoolean(ENABLED, false);
    }

    static boolean enable(Context c) {
        try {
            scheduleAll(c);
            boolean saved = prefs(c).edit().putBoolean(ENABLED, true).commit();
            if (saved) {
                prefs(c).edit().putString("lastResult",
                        "两次定时已启用；等待 04:01 / 07:00 执行").apply();
            }
            return saved;
        } catch (RuntimeException e) {
            cancelAll(c);
            prefs(c).edit().putBoolean(ENABLED, false).apply();
            prefs(c).edit().putString("lastResult", "定时注册失败：" + e.getClass().getSimpleName()).apply();
            return false;
        }
    }

    static void disable(Context c) {
        prefs(c).edit().putBoolean(ENABLED, false)
                .putString("lastResult", "两次定时已关闭").commit();
        cancelAll(c);
    }

    static void scheduleAll(Context c) {
        for (int[] time : TIMES) scheduleOne(c, time[0], time[1], time[2]);
    }

    static void scheduleOne(Context c, int hour, int minute, int id) {
        AlarmManager alarm = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (alarm == null) throw new IllegalStateException("AlarmManager unavailable");
        long next = ScheduleMath.nextTime(System.currentTimeMillis(), hour, minute,
                TimeZone.getDefault());
        Intent intent = new Intent(c, AlarmReceiver.class);
        intent.putExtra("slot", id);
        intent.putExtra("scheduled", next);
        PendingIntent pi = PendingIntent.getBroadcast(c, id, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pi);
    }

    static void cancelAll(Context c) {
        AlarmManager alarm = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (alarm == null) return;
        for (int[] time : TIMES) {
            Intent i = new Intent(c, AlarmReceiver.class);
            PendingIntent pi = PendingIntent.getBroadcast(c, time[2], i,
                    PendingIntent.FLAG_NO_CREATE | PendingIntent.FLAG_IMMUTABLE);
            if (pi != null) {
                alarm.cancel(pi);
                pi.cancel();
            }
        }
    }
}
