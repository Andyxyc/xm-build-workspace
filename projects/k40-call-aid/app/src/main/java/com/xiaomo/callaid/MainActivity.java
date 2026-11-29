package com.xiaomo.callaid;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.provider.Settings;
import android.speech.tts.TextToSpeech;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/** 字体较大的来电语音测试页。 */
public final class MainActivity extends Activity {
    private final ChineseTts voice = new ChineseTts();
    private TextView state;
    private TextView listenButton;

    @Override public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        LinearLayout root = new LinearLayout(this);
        root.setPadding(dp(22), dp(34), dp(22), dp(26));
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.WHITE);

        TextView heading = text("长辈来电助手", 30, true);
        root.addView(heading);
        TextView desc = text("来电时轻点右侧绿色接听键。\n"
                + "通讯录中的备注将通过中文语音播报。", 23, false);
        add(root, desc, 24);

        state = text("正在检查手机语音服务…", 22, false);
        add(root, state, 26);

        listenButton = action("试听播报", 26, Color.rgb(18, 152, 73));
        listenButton.setOnClickListener(v -> {
            if (voice.isScanning()) {
                state.setText("正在检测中文语音引擎，请稍后再点");
                return;
            }
            if (!voice.isReady()) {
                state.setText("没有可用中文语音引擎。请先下载安装中文引擎并设为系统首选，再重新检查");
                return;
            }
            if (voice.speak("家人来电话了，请点击绿色接听按钮", "self-test")) {
                state.setText("已发送试听，请确认是否听到声音；未听到请检查铃声音量");
            } else {
                state.setText("试听失败，请重新检查语音引擎");
            }
        });
        add(root, listenButton, 18);

        TextView retry = action("重新检查语音", 23, Color.rgb(42, 93, 144));
        retry.setOnClickListener(v -> startDetect());
        add(root, retry, 16);

        TextView install = action("下载离线中文语音引擎", 22, Color.rgb(96, 103, 111));
        install.setOnClickListener(v -> {
            try {
                Intent intent = new Intent(Intent.ACTION_VIEW,
                        android.net.Uri.parse("https://f-droid.org/packages/com.benjaminwan.chinesettstflite/"));
                intent.addCategory(Intent.CATEGORY_BROWSABLE);
                startActivity(intent);
                state.setText("安装后在系统文字转语音设置里选择中文引擎，再回来重新检查");
            } catch (Throwable e) {
                state.setText("无法打开浏览器。请访问 F-Droid 搜索 ChineseTtsTflite");
            }
        });
        add(root, install, 14);

        TextView settings = action("打开语音设置", 22, Color.rgb(96, 103, 111));
        settings.setOnClickListener(v -> openSettings());
        add(root, settings, 14);

        TextView tip = text("安装中文引擎后，在系统文字转语音设置里设为首选。试听成功，再用另一部手机拨打联系人号码，"
                + "确认来电报备注、接通后立即停止。", 18, false);
        add(root, tip, 24);

        setContentView(root);
        startDetect();
    }

    private void startDetect() {
        voice.start(this, (message, ready) -> runOnUiThread(() -> {
            if (state != null) state.setText(message);
        }));
    }

    private void openSettings() {
        // OEM 设置页面动作不统一，先试常见 TTS 设置，再退回系统辅助功能。
        try {
            Intent intent = new Intent("com.android.settings.TTS_SETTINGS");
            if (intent.resolveActivity(getPackageManager()) != null) {
                startActivity(intent);
                return;
            }
        } catch (Throwable ignored) {}
        try {
            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            state.setText("在系统辅助功能里查找“文字转语音输出”");
        } catch (ActivityNotFoundException e) {
            state.setText("当前系统无法打开语音设置页面");
        }
    }

    private TextView text(String content, int sp, boolean bold) {
        TextView t = new TextView(this);
        t.setText(content);
        t.setTextColor(Color.rgb(28, 31, 36));
        t.setTextSize(sp);
        t.setLineSpacing(dp(5), 1f);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private TextView action(String label, int sp, int color) {
        TextView t = text(label, sp, true);
        t.setTextColor(Color.WHITE);
        t.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(22));
        t.setBackground(bg);
        t.setMinHeight(dp(66));
        t.setClickable(true);
        t.setFocusable(true);
        return t;
    }

    private void add(LinearLayout parent, TextView view, int topDp) {
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        layout.topMargin = dp(topDp);
        parent.addView(view, layout);
    }

    private int dp(int value) {
        return Math.round(getResources().getDisplayMetrics().density * value);
    }

    @Override protected void onDestroy() {
        voice.shutdown();
        super.onDestroy();
    }
}
