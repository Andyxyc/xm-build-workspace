package com.xiaomo.callaid;

import android.app.Activity;
import android.os.Bundle;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioAttributes;
import android.speech.tts.TextToSpeech;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.view.Gravity;
import android.view.ViewGroup;
import java.util.Locale;

/** 简明大字体语音引擎试听页；不需要额外电话或联系人权限。 */
public final class MainActivity extends Activity {
    private TextToSpeech tts;
    private boolean ready;
    private TextView state;

    @Override public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        LinearLayout root = new LinearLayout(this);
        root.setPadding(dp(24), dp(36), dp(24), dp(24));
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.WHITE);

        TextView heading = text("长辈来电助手", 28, true);
        root.addView(heading);
        TextView description = text(
                "来电时显示大绿色接听键，轻点即可接听。\n\n来电姓名播报使用系统中文语音引擎；首次使用请先试听。",
                22, false);
        LinearLayout.LayoutParams desc = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        desc.topMargin = dp(22);
        root.addView(description, desc);

        state = text("正在检查中文语音...", 20, false);
        LinearLayout.LayoutParams statusLayout = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        statusLayout.topMargin = dp(32);
        root.addView(state, statusLayout);

        TextView tryButton = text("试听播报", 25, true);
        tryButton.setGravity(Gravity.CENTER);
        tryButton.setTextColor(Color.WHITE);
        GradientDrawable background = new GradientDrawable();
        background.setColor(Color.rgb(18, 152, 73));
        background.setCornerRadius(dp(24));
        tryButton.setBackground(background);
        tryButton.setOnClickListener(v -> {
            if (!ready || tts == null) {
                state.setText("中文语音未就绪，请在系统设置中检查文字转语音");
                return;
            }
            int outcome = tts.speak("家人来电话了，请点击绿色接听按钮",
                    TextToSpeech.QUEUE_FLUSH, null, "self-test");
            state.setText(outcome == TextToSpeech.SUCCESS ?
                    "已发送试听请求，请检查铃声音量" : "试听失败，请检查语音引擎");
        });
        LinearLayout.LayoutParams buttonParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(76));
        buttonParams.topMargin = dp(22);
        root.addView(tryButton, buttonParams);
        setContentView(root);

        tts = new TextToSpeech(this, result -> runOnUiThread(() -> {
            if (result != TextToSpeech.SUCCESS || tts == null) {
                state.setText("语音引擎初始化失败");
                return;
            }
            int lang = tts.setLanguage(Locale.SIMPLIFIED_CHINESE);
            if (lang == TextToSpeech.LANG_NOT_SUPPORTED ||
                    lang == TextToSpeech.LANG_MISSING_DATA) {
                state.setText("缺少中文语音包，请安装中文 TTS");
                return;
            }
            tts.setSpeechRate(0.92f);
            tts.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build());
            ready = true;
            state.setText("中文语音已就绪，可以试听");
        }));
    }

    private TextView text(String value, int sp, boolean bold) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextColor(Color.BLACK);
        view.setTextSize(sp);
        view.setLineSpacing(dp(4), 1.0f);
        if (bold) view.setTypeface(Typeface.DEFAULT_BOLD);
        return view;
    }

    private int dp(int val) {
        return Math.round(getResources().getDisplayMetrics().density * val);
    }

    @Override protected void onDestroy() {
        if (tts != null) {
            tts.stop();
            tts.shutdown();
            tts = null;
        }
        super.onDestroy();
    }
}
