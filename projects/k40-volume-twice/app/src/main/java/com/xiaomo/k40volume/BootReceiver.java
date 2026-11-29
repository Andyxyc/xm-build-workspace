package com.xiaomo.k40volume;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Recover exactly two alarms after reboot or local time changes. */
public final class BootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent i) {
        if (i == null || !AlarmPlan.enabled(c)) return;
        try {
            AlarmPlan.scheduleAll(c);
        } catch (RuntimeException e) {
            AlarmPlan.prefs(c).edit().putString("lastResult",
                    "重启/时间变更后预约失败：" + e.getClass().getSimpleName()).apply();
        }
    }
}
