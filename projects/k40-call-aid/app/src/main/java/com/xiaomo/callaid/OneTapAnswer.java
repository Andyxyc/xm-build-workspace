package com.xiaomo.callaid;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.telecom.Call;
import android.telecom.VideoProfile;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.lang.ref.WeakReference;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;

/** 在原生 InCallActivity 上增设独立的大绿色接听按钮，保留原有上滑与拒接操作。 */
final class OneTapAnswer {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final int VIEW_ID = 0x017ac022; // 仅本次进程使用的视图 ID
    private static WeakReference<Activity> activityRef = new WeakReference<>(null);
    private static WeakReference<Object> presenterRef = new WeakReference<>(null);
    private static boolean ringing;
    private static long lastTap;

    private OneTapAnswer() {}

    static void hookActivityResume() {
        try {
            XposedBridge.hookAllMethods(Activity.class, "onResume", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    if (!(param.thisObject instanceof Activity)) return;
                    Activity activity = (Activity) param.thisObject;
                    String cls = activity.getClass().getName();
                    if (!cls.startsWith("com.android.incallui.") ||
                            !cls.toLowerCase().contains("incallactivity")) return;
                    activityRef = new WeakReference<>(activity);
                    MAIN.post(() -> refresh(activity));
                }
            });
        } catch (Throwable e) {
            Logger.note("来电页面监听无法注册: " + e.getClass().getSimpleName());
        }
    }

    static void incoming(Object presenter) {
        presenterRef = new WeakReference<>(presenter);
        ringing = true;
        Activity current = activityRef.get();
        if (current != null) MAIN.post(() -> refresh(current));
    }

    static void ended() {
        ringing = false;
        Activity current = activityRef.get();
        if (current != null) MAIN.post(() -> refresh(current));
    }

    private static void refresh(Activity activity) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        FrameLayout root = activity.findViewById(android.R.id.content);
        if (root == null) return;
        View old = root.findViewById(VIEW_ID);
        Object presenter = presenterRef.get();
        if (!ringing || presenter == null || CallDetails.incomingCall(presenter) == null) {
            if (old != null) root.removeView(old);
            return;
        }
        if (old != null) return;
        TextView button = new TextView(activity);
        button.setId(VIEW_ID);
        button.setText("接听");
        button.setTextSize(33);
        button.setTypeface(Typeface.DEFAULT_BOLD);
        button.setGravity(Gravity.CENTER);
        button.setTextColor(Color.WHITE);
        button.setContentDescription("点击接听电话");
        button.setClickable(true);
        button.setFocusable(true);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.rgb(18, 152, 73));
        bg.setCornerRadius(dp(activity, 40));
        button.setBackground(bg);
        // 仅覆盖屏幕右侧区域；左边系统拒接按钮始终保持可点。
        int screenWidth = activity.getResources().getDisplayMetrics().widthPixels;
        int buttonWidth = Math.min(dp(activity, 208),
                Math.max(dp(activity, 164), Math.round(screenWidth * 0.51f)));
        FrameLayout.LayoutParams layout = new FrameLayout.LayoutParams(
                buttonWidth, dp(activity, 96), Gravity.BOTTOM | Gravity.END);
        layout.rightMargin = dp(activity, 9);
        layout.bottomMargin = dp(activity, 128);
        button.setElevation(dp(activity, 16));
        button.setOnClickListener(v -> answer(activity));
        root.addView(button, layout);
        Logger.note("来电页单击接听按钮已显示");
    }

    private static void answer(Activity activity) {
        long now = android.os.SystemClock.elapsedRealtime();
        if (now - lastTap < 1200) return;
        lastTap = now;
        Object presenter = presenterRef.get();
        if (!ringing || presenter == null) return;
        try {
            Object incoming = CallDetails.incomingCall(presenter);
            if (incoming == null) {
                Toast.makeText(activity, "来电已结束", Toast.LENGTH_SHORT).show();
                ended();
                return;
            }
            Call telecomCall = CallDetails.telecomCall(incoming);
            if (telecomCall != null) {
                if (telecomCall.getState() != Call.STATE_RINGING &&
                        telecomCall.getState() != Call.STATE_SIMULATED_RINGING) {
                    Toast.makeText(activity, "当前不是响铃状态", Toast.LENGTH_SHORT).show();
                    ended();
                    return;
                }
                telecomCall.answer(VideoProfile.STATE_AUDIO_ONLY);
            } else {
                // 原生 Dialer 的 TelecomAdapter：只在存在来电对象且用户点击时调用。
                if (!CallDetails.answerViaTelecomAdapter(incoming, presenter)) {
                    Toast.makeText(activity, "请使用原来的滑动接听", Toast.LENGTH_LONG).show();
                    Logger.note("找不到可用的接听 API");
                    return;
                }
            }
            Logger.note("用户点击接听，已向系统发送接听请求");
            Announcer.ended();
            ended();
        } catch (Throwable e) {
            Logger.note("点击接听失败: " + e.getClass().getSimpleName());
            Toast.makeText(activity, "接听失败，请使用原来的滑动按钮", Toast.LENGTH_LONG).show();
        }
    }

    private static int dp(Activity a, int d) {
        return Math.round(a.getResources().getDisplayMetrics().density * d);
    }
}
