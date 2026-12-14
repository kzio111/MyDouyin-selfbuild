package com.yq.dyprobe;

import android.app.Activity;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

/** The module app: a plain settings screen that writes the prefs LSPosed mirrors to the hook side. */
public final class SettingsActivity extends Activity {
    private SharedPreferences prefs;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(Cfg.GROUP, MODE_PRIVATE);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(0xFF0B0D12);

        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(dp(20), dp(28), dp(20), dp(36));

        TextView title = text("MyDouyin 播放信息", 24f, 0xFFF2F7FF, true);
        column.addView(title);

        TextView subtitle = text("LSPosed 模块 · 分辨率 / 码率 / H.264·H.265", 12f, 0x99B6C2D9, false);
        LinearLayout.LayoutParams subLp = wrap();
        subLp.topMargin = dp(6);
        column.addView(subtitle, subLp);

        addSection(column, "显示");

        addSwitch(column, Cfg.K_ENABLED, true, "启用悬浮卡片", "关闭后播放器内不再显示任何内容");
        addSwitch(column, Cfg.K_CODEC, true, "显示编码格式", "H.264 / H.265 以及底层 MIME");
        addSwitch(column, Cfg.K_MEASURED, true, "显示实测速率", "视频没有声明码率时作为参考值");
        addSwitch(column, Cfg.K_DECODER, true, "显示解码器", "硬解 / 软解与具体组件名");
        addSwitch(column, Cfg.K_COMPACT, false, "默认收起", "打开播放器时先显示成小胶囊");
        addSwitch(column, Cfg.K_UNIT_MB, false, "码率用 MB/s 显示", "默认 Mbps；也可以直接单击卡片切换");
        addSwitch(column, Cfg.K_FPS, true, "统计实测帧率", "关闭后不再按帧计数，省一点每帧开销");

        TextView stepsTitle = text("使用步骤", 13f, 0xFFF2F7FF, true);
        LinearLayout.LayoutParams stepsTitleLp = wrap();
        stepsTitleLp.topMargin = dp(24);
        column.addView(stepsTitle, stepsTitleLp);

        TextView steps = text(
                "1. 在 LSPosed 中启用本模块，作用域勾选「MyDouyin」。\n"
                        + "2. 强行停止 MyDouyin 后重新打开（或重启设备）。\n"
                        + "3. 播放任意视频，左上角出现信息卡片。\n"
                        + "4. 单击卡片在 Mbps / MB/s 之间切换码率单位。\n"
                        + "5. 双击卡片收起为小胶囊，双击胶囊重新展开。\n"
                        + "6. 长按任意位置临时隐藏；电视遥控器连按两次「确定」同样收起。",
                12.5f, 0xB3C7D3E6, false);
        steps.setLineSpacing(dp(4), 1f);
        LinearLayout.LayoutParams stepsLp = wrap();
        stepsLp.topMargin = dp(10);
        column.addView(steps, stepsLp);

        Button reset = new Button(this);
        reset.setText("恢复默认设置");
        reset.setAllCaps(false);
        reset.setOnClickListener(v -> {
            prefs.edit().clear().apply();
            recreate();
        });
        LinearLayout.LayoutParams resetLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        resetLp.topMargin = dp(26);
        column.addView(reset, resetLp);

        TextView footer = text("修改即时生效，无需重启播放器。", 11f, 0x66A9B7CC, false);
        LinearLayout.LayoutParams footerLp = wrap();
        footerLp.topMargin = dp(16);
        column.addView(footer, footerLp);

        scroll.addView(column, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(scroll);
    }

    private void addSwitch(LinearLayout parent, String key, boolean def, String title, String desc) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(13), dp(14), dp(13));

        GradientDrawable background = new GradientDrawable();
        background.setColor(0xFF141A24);
        background.setCornerRadius(dp(14));
        background.setStroke(Math.max(1, dp(0.6f)), 0x14FFFFFF);
        row.setBackground(background);

        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowLp.topMargin = dp(10);

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.addView(text(title, 15f, 0xFFF2F7FF, true));
        TextView description = text(desc, 11f, 0x88A9B7CC, false);
        LinearLayout.LayoutParams descLp = wrap();
        descLp.topMargin = dp(3);
        texts.addView(description, descLp);
        row.addView(texts, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Switch toggle = new Switch(this);
        toggle.setChecked(prefs.getBoolean(key, def));
        toggle.setOnCheckedChangeListener((button, checked) ->
                prefs.edit().putBoolean(key, checked).apply());
        try {
            toggle.setThumbTintList(ColorStateList.valueOf(0xFF37E6FF));
            toggle.setTrackTintList(ColorStateList.valueOf(0x5537E6FF));
        } catch (Throwable ignored) {
        }
        row.addView(toggle);

        parent.addView(row, rowLp);
    }

    private void addSection(LinearLayout parent, String title) {
        TextView view = text(title, 11f, 0x88A9B7CC, true);
        view.setLetterSpacing(0.12f);
        LinearLayout.LayoutParams lp = wrap();
        lp.topMargin = dp(22);
        lp.bottomMargin = dp(2);
        parent.addView(view, lp);
    }

    private LinearLayout.LayoutParams wrap() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private TextView text(String content, float sp, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(content);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        view.setTextColor(color);
        if (bold) {
            view.setTypeface(Typeface.DEFAULT_BOLD);
        }
        return view;
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
