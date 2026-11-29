package com.xiaomo.k40volume;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.os.Bundle;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

public final class MainActivity extends Activity {
    private TextView info;
    private TextView state;

    @Override public void onCreate(Bundle data) {
        super.onCreate(data);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.WHITE);
        root.setPadding(dp(22), dp(36), dp(22), dp(25));

        TextView title = text("定时音量", 30, true);
        add(root, title, 0);

        TextView summary = text("凌晨 04:01　30%\n早上 07:00　30%\n\n只在这两个时间点调整一次。其余时间手动调音量不会被覆盖。", 23, false);
        add(root, summary, 20);

        info = text("", 20, false);
        add(root, info, 20);

        TextView enable = button("启用定时", Color.rgb(18, 147, 78));
        enable.setOnClickListener(v -> {
            boolean ok = AlarmPlan.enable(this);
            state.setText(ok ? "定时已预约；重启后仍会恢复预约" :
                    "系统拒绝定时。请查看下方状态或精确定时权限");
            update();
        });
        add(root, enable, 22);

        TextView disable = button("关闭定时", Color.rgb(93, 98, 109));
        disable.setOnClickListener(v -> {
            AlarmPlan.disable(this);
            state.setText("定时已关闭；当前音量保持不变");
            update();
        });
        add(root, disable, 14);

        state = text("", 18, false);
        add(root, state, 18);
        TextView foot = text("闲鱼 心中都是莫", 15, false);
        add(root, foot, 30);
        setContentView(root);
        update();
    }

    private void update() {
        boolean enabled = AlarmPlan.enabled(this);
        String next4 = stamp(ScheduleMath.nextTime(System.currentTimeMillis(),
                4, 1, TimeZone.getDefault()));
        String next7 = stamp(ScheduleMath.nextTime(System.currentTimeMillis(),
                7, 0, TimeZone.getDefault()));
        info.setText((enabled ? "当前状态：已启用" : "当前状态：未启用") +
                "\n下一次凌晨： " + next4 +
                "\n下一次早上： " + next7);
        state.setText(AlarmPlan.prefs(this).getString("lastResult", ""));
    }

    private String stamp(long millis) {
        return new SimpleDateFormat("MM月dd日 HH:mm", Locale.CHINA)
                .format(new Date(millis));
    }

    private TextView text(String s, int size, boolean bold) {
        TextView v = new TextView(this);
        v.setText(s);
        v.setTextSize(size);
        v.setTextColor(Color.rgb(25, 29, 36));
        if (bold) v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setLineSpacing(dp(6), 1.0f);
        return v;
    }

    private TextView button(String s, int color) {
        TextView v = text(s, 24, true);
        v.setTextColor(Color.WHITE);
        v.setGravity(Gravity.CENTER);
        v.setMinHeight(dp(67));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(18));
        bg.setColor(color);
        v.setBackground(bg);
        v.setClickable(true);
        v.setFocusable(true);
        return v;
    }

    private void add(LinearLayout root, TextView v, int gap) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(gap);
        root.addView(v, p);
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
