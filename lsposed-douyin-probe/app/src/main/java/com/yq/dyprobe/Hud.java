package com.yq.dyprobe;

import android.app.Activity;
import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Locale;

/**
 * Compact playback HUD.
 *
 * <p>Expanded: a 216dp-wide card with a hairline divider — title + codec chip, resolution +
 * quality chip, bitrate (primary unit) with a small secondary line (other unit), decoder.
 * Collapsed: a slim pill showing quality · bitrate.</p>
 *
 * <p>Single tap switches Mbps ↔ MB/s, double tap collapses/expands, drag moves, long press hides
 * until the next resume; a double DPAD_CENTER press does the same as a double tap on TV.</p>
 */
public final class Hud {
    private static final String TAG_KEY = "com.yq.dyprobe.HUD";
    private static final Hud INSTANCE = new Hud();

    private static final int C_BG_TOP = 0xF2151B26;
    private static final int C_BG_BOTTOM = 0xF2080B10;
    private static final int C_STROKE = 0x2EFFFFFF;
    private static final int C_HAIRLINE = 0x1AFFFFFF;
    private static final int C_LABEL = 0x99AEBACE;
    private static final int C_VALUE = 0xFFF4F8FF;
    private static final int C_SUB = 0x88A2B0C4;
    private static final int C_ACCENT_A = 0xFF37E6FF;
    private static final int C_ACCENT_B = 0xFF8B5CF6;
    private static final int C_H264 = 0xFF7CF0B6;
    private static final int C_H265 = 0xFF8FBEFF;
    private static final int C_IDLE = 0xFF6B7686;

    public static Hud get() {
        return INSTANCE;
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Probe probe = Probe.get();

    private ViewGroup host;
    private FrameLayout root;
    private LinearLayout card;
    private LinearLayout badge;
    private TextView dot;
    private TextView codecChip;
    private TextView qualityChip;
    private TextView resText;
    private TextView pillText;
    private TextView bitrateMain;
    private TextView speedMain;
    private TextView decoderText;
    private TextView hintText;
    private GestureDetector gesture;
    private GradientDrawable dotDrawable;

    /** null = follow the module setting, otherwise the user's in-card choice. */
    private Boolean unitOverride;
    private boolean collapsed;
    private boolean hidden;
    private boolean ticking;
    private float downRawX;
    private float downRawY;
    private float startTx;
    private float startTy;
    private boolean dragging;
    private long lastDpadAt;
    private int cardWidthPx;

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            ticking = false;
            if (root == null || hidden || root.getParent() == null) {
                return;
            }
            if (!Cfg.enabled()) {
                root.setVisibility(View.GONE);
                schedule();
                return;
            }
            if (probe.isIdleFor(700L)) {
                root.setVisibility(View.GONE);
                schedule();
                return;
            }
            if (root.getVisibility() != View.VISIBLE) {
                root.setVisibility(View.VISIBLE);
            }
            ticking = true;
            try {
                probe.throughput().sample();
                render(probe.snapshot());
                applyCfg();
            } catch (Throwable ignored) {
            }
            schedule();
        }
    };

    private Hud() {
    }

    private void schedule() {
        ticking = true;
        main.removeCallbacks(ticker);
        main.postDelayed(ticker, 1000L);
    }

    public void attach(Activity activity) {
        if (activity == null) {
            return;
        }
        final Activity target = activity;
        main.post(() -> {
            try {
                attachOnMain(target);
            } catch (Throwable ignored) {
            }
        });
    }

    private void attachOnMain(Activity activity) {
        View decor = activity.getWindow() == null ? null : activity.getWindow().getDecorView();
        if (!(decor instanceof ViewGroup)) {
            return;
        }
        ViewGroup newHost = (ViewGroup) decor;
        if (root != null && root.getParent() == newHost) {
            root.setVisibility(Cfg.enabled() && !probe.isIdleFor(700L) ? View.VISIBLE : View.GONE);
            hidden = false;
            schedule();
            return;
        }
        if (root != null && root.getParent() instanceof ViewGroup) {
            ((ViewGroup) root.getParent()).removeView(root);
        }
        if (host != newHost) {
            root = null; // different Activity: rebuild so the old one is not pinned
        }
        host = newHost;
        if (root == null) {
            build(activity);
        }
        hidden = false;
        if (root.getParent() == null) {
            host.addView(root, layoutParams(activity));
            root.setAlpha(0f);
            root.setScaleX(0.94f);
            root.setScaleY(0.94f);
            root.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(180L)
                    .setInterpolator(new DecelerateInterpolator()).start();
        }
        collapsed = Cfg.compact();
        applyCollapsed(collapsed, false);
        root.setVisibility(Cfg.enabled() && !probe.isIdleFor(700L) ? View.VISIBLE : View.GONE);
        render(probe.snapshot());
        schedule();
    }

    private FrameLayout.LayoutParams layoutParams(Context ctx) {
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.START);
        lp.leftMargin = dp(ctx, 12);
        lp.topMargin = dp(ctx, 56);
        return lp;
    }

    private void build(Context ctx) {
        float density = ctx.getResources().getDisplayMetrics().density;
        int screenDp = Math.round(ctx.getResources().getDisplayMetrics().widthPixels / density);
        cardWidthPx = dp(ctx, Math.min(Math.max(screenDp - 24, 176), 196));

        root = new FrameLayout(ctx);
        root.setTag(TAG_KEY);
        root.setClipChildren(false);
        root.setClipToPadding(false);

        gesture = new GestureDetector(ctx, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(MotionEvent e) {
                return true;
            }

            @Override
            public boolean onSingleTapConfirmed(MotionEvent e) {
                if (card != null && card.getVisibility() == View.VISIBLE) {
                    toggleUnit();
                    return true;
                }
                if (badge != null && badge.getVisibility() == View.VISIBLE) {
                    applyCollapsed(false, true);
                    return true;
                }
                return false;
            }

            @Override
            public boolean onDoubleTap(MotionEvent e) {
                toggleCollapsed();
                return true;
            }

            @Override
            public void onLongPress(MotionEvent e) {
                hideForSession();
            }
        });

        root.setOnTouchListener((view, event) -> {
            gesture.onTouchEvent(event);
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downRawX = event.getRawX();
                    downRawY = event.getRawY();
                    startTx = view.getTranslationX();
                    startTy = view.getTranslationY();
                    dragging = false;
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    float dx = event.getRawX() - downRawX;
                    float dy = event.getRawY() - downRawY;
                    if (!dragging && Math.hypot(dx, dy) > dp(ctx, 7)) {
                        dragging = true;
                    }
                    if (dragging) {
                        view.setTranslationX(startTx + dx);
                        view.setTranslationY(startTy + dy);
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    dragging = false;
                    return true;
                default:
                    return true;
            }
        });

        card = buildCard(ctx);
        badge = buildBadge(ctx);
        badge.setVisibility(View.GONE);

        root.addView(card, new FrameLayout.LayoutParams(
                cardWidthPx, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(badge, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private LinearLayout buildCard(Context ctx) {
        LinearLayout view = new LinearLayout(ctx);
        view.setOrientation(LinearLayout.VERTICAL);
        view.setElevation(dp(ctx, 8));
        view.setClipToOutline(true);
        view.setOutlineProvider(ViewOutlineProvider.BACKGROUND);

        GradientDrawable background = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, new int[]{C_BG_TOP, C_BG_BOTTOM});
        background.setCornerRadius(dp(ctx, 14));
        background.setStroke(Math.max(1, dp(ctx, 1)), C_STROKE);
        view.setBackground(background);
        view.setPadding(dp(ctx, 10), dp(ctx, 8), dp(ctx, 10), dp(ctx, 7));

        // 2dp accent line
        View accent = new View(ctx);
        GradientDrawable accentBg = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT, new int[]{C_ACCENT_A, C_ACCENT_B});
        accentBg.setCornerRadius(dp(ctx, 2));
        accent.setBackground(accentBg);
        LinearLayout.LayoutParams accentLp = new LinearLayout.LayoutParams(
                dp(ctx, 28), Math.max(2, dp(ctx, 1.5f)));
        accentLp.bottomMargin = dp(ctx, 6);
        view.addView(accent, accentLp);

        // header: dot + title + codec chip
        LinearLayout header = new LinearLayout(ctx);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        dot = new TextView(ctx);
        dotDrawable = new GradientDrawable();
        dotDrawable.setShape(GradientDrawable.OVAL);
        dotDrawable.setColor(C_ACCENT_A);
        dot.setBackground(dotDrawable);
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dp(ctx, 4), dp(ctx, 4));
        dotLp.rightMargin = dp(ctx, 4);
        header.addView(dot, dotLp);

        TextView title = label(ctx, "播放信息", 8.5f, C_LABEL);
        title.setLetterSpacing(0.12f);
        header.addView(title, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        codecChip = chip(ctx, "—", C_SUB);
        header.addView(codecChip, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        view.addView(header, wrap());

        // resolution + quality chip
        LinearLayout resRow = new LinearLayout(ctx);
        resRow.setOrientation(LinearLayout.HORIZONTAL);
        resRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams resRowLp = wrap();
        resRowLp.topMargin = dp(ctx, 4);

        resText = label(ctx, "等待视频…", 16f, C_VALUE);
        resText.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        resText.setSingleLine(true);
        resText.setEllipsize(TextUtils.TruncateAt.END);
        resText.setShadowLayer(6f, 0f, 1f, 0x66000000);
        resRow.addView(resText, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        qualityChip = chip(ctx, "—", C_ACCENT_A);
        LinearLayout.LayoutParams chipLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        chipLp.leftMargin = dp(ctx, 5);
        resRow.addView(qualityChip, chipLp);
        view.addView(resRow, resRowLp);

        // hairline
        View divider = new View(ctx);
        divider.setBackgroundColor(C_HAIRLINE);
        LinearLayout.LayoutParams dividerLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(ctx, 0.6f)));
        dividerLp.topMargin = dp(ctx, 5);
        dividerLp.bottomMargin = dp(ctx, 4);
        view.addView(divider, dividerLp);

        LinearLayout bitrateRow = new LinearLayout(ctx);
        bitrateRow.setOrientation(LinearLayout.HORIZONTAL);
        bitrateRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams bitrateLp = wrap();
        bitrateLp.topMargin = dp(ctx, 2);
        bitrateRow.addView(label(ctx, "码率", 9f, C_LABEL),
                new LinearLayout.LayoutParams(dp(ctx, 46), ViewGroup.LayoutParams.WRAP_CONTENT));
        bitrateMain = label(ctx, "—", 11f, C_VALUE);
        bitrateMain.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        bitrateMain.setSingleLine(true);
        bitrateMain.setEllipsize(TextUtils.TruncateAt.END);
        bitrateRow.addView(bitrateMain, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        view.addView(bitrateRow, bitrateLp);

        LinearLayout speedRow = new LinearLayout(ctx);
        speedRow.setOrientation(LinearLayout.HORIZONTAL);
        speedRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams speedLp = wrap();
        speedLp.topMargin = dp(ctx, 2);
        speedRow.addView(label(ctx, "下载速度", 9f, C_LABEL),
                new LinearLayout.LayoutParams(dp(ctx, 46), ViewGroup.LayoutParams.WRAP_CONTENT));
        speedMain = label(ctx, "—", 11f, C_VALUE);
        speedMain.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        speedMain.setSingleLine(true);
        speedMain.setEllipsize(TextUtils.TruncateAt.END);
        speedRow.addView(speedMain, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        view.addView(speedRow, speedLp);

        decoderText = label(ctx, "", 8f, C_SUB);
        decoderText.setTypeface(Typeface.MONOSPACE);
        decoderText.setSingleLine(true);
        decoderText.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams decoderLp = wrap();
        decoderLp.topMargin = dp(ctx, 3);
        view.addView(decoderText, decoderLp);

        hintText = label(ctx, "单击换单位 · 双击收起", 7.5f, C_SUB);
        hintText.setSingleLine(true);
        hintText.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams hintLp = wrap();
        hintLp.topMargin = dp(ctx, 5);
        view.addView(hintText, hintLp);

        return view;
    }

    private LinearLayout buildBadge(Context ctx) {
        LinearLayout view = new LinearLayout(ctx);
        view.setOrientation(LinearLayout.HORIZONTAL);
        view.setGravity(Gravity.CENTER_VERTICAL);
        view.setElevation(dp(ctx, 6));

        GradientDrawable background = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT, new int[]{C_BG_TOP, C_BG_BOTTOM});
        background.setCornerRadius(dp(ctx, 99));
        background.setStroke(Math.max(1, dp(ctx, 1)), 0x5537E6FF);
        view.setBackground(background);
        view.setPadding(dp(ctx, 8), dp(ctx, 4), dp(ctx, 10), dp(ctx, 4));

        View pillDot = new View(ctx);
        GradientDrawable dotBg = new GradientDrawable();
        dotBg.setShape(GradientDrawable.OVAL);
        dotBg.setColor(C_ACCENT_A);
        pillDot.setBackground(dotBg);
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(dp(ctx, 4), dp(ctx, 4));
        dotLp.rightMargin = dp(ctx, 5);
        view.addView(pillDot, dotLp);

        pillText = label(ctx, "—", 9f, C_VALUE);
        pillText.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        pillText.setSingleLine(true);
        pillText.setEllipsize(TextUtils.TruncateAt.END);
        pillText.setMaxWidth(cardWidthPx - dp(ctx, 40));
        view.addView(pillText, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return view;
    }

    private LinearLayout.LayoutParams wrap() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private TextView label(Context ctx, String text, float sp, int color) {
        TextView view = new TextView(ctx);
        view.setText(text);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        view.setTextColor(color);
        view.setIncludeFontPadding(false);
        return view;
    }

    private TextView chip(Context ctx, String text, int color) {
        TextView view = new TextView(ctx);
        view.setText(text);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 8f);
        view.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        view.setIncludeFontPadding(false);
        GradientDrawable background = new GradientDrawable();
        background.setCornerRadius(dp(ctx, 4));
        background.setColor(tint(color, 0x22));
        view.setBackground(background);
        view.setPadding(dp(ctx, 4), dp(ctx, 1.5f), dp(ctx, 4), dp(ctx, 1.5f));
        setChipColor(view, color);
        return view;
    }

    private static void setChipColor(TextView view, int color) {
        view.setTextColor(color);
        if (view.getBackground() instanceof GradientDrawable) {
            ((GradientDrawable) view.getBackground().mutate()).setColor(tint(color, 0x22));
        }
    }

    private static int tint(int color, int alpha) {
        return (color & 0x00FFFFFF) | (alpha << 24);
    }

    private void applyCfg() {
        if (codecChip != null) {
            codecChip.setVisibility(Cfg.showCodec() ? View.VISIBLE : View.GONE);
        }
        if (decoderText != null) {
            boolean show = Cfg.showDecoder();
            decoderText.setVisibility(show && decoderText.length() > 0 ? View.VISIBLE : View.GONE);
        }
    }

    private void render(Facts f) {
        if (f == null) {
            return;
        }
        boolean hasVideo = f.hasVideo();
        String sizeLabel = hasVideo ? resolutionLabel(f.width, f.height) : "—";
        long age = f.at > 0 ? SystemClock.elapsedRealtime() - f.at : -1L;
        boolean stale = age > 6000L;
        boolean mbs = unitOverride != null ? unitOverride : Cfg.unitMbs();

        if (resText != null) {
            resText.setText(hasVideo
                    ? String.format(Locale.US, "%d × %d", f.width, f.height)
                    : "等待视频…");
        }
        if (qualityChip != null) {
            qualityChip.setText(sizeLabel);
        }
        if (dotDrawable != null) {
            dotDrawable.setColor(stale ? C_IDLE : C_ACCENT_A);
        }

        if (codecChip != null) {
            String shortCodec = Codec.shortLabel(f.mime, f.codecs);
            int color = Codec.isHevc(f.mime, f.codecs) ? C_H265
                    : shortCodec.startsWith("H.264") ? C_H264 : C_SUB;
            codecChip.setText(shortCodec);
            setChipColor(codecChip, color);
        }

        double measured = probe.throughput().bps();
        double metered = BitrateMeter.get().bps();
        double declared = metered > 0 ? metered : f.bitrate;
        if (bitrateMain != null) {
            bitrateMain.setText(declared > 0 ? formatRate(declared, mbs) : "—");
        }
        if (speedMain != null) {
            speedMain.setText(measured > 0 ? formatRate(measured, mbs) : "—");
        }

        if (decoderText != null) {
            decoderText.setText(f.decoder == null || f.decoder.isEmpty()
                    ? ""
                    : Codec.kind(f.decoder) + " · " + f.decoder);
        }
        if (hintText != null) {
            hintText.setText("单击换单位 · 双击收起" + (stale ? " · 已暂停" : ""));
        }
        if (pillText != null) {
            if (!hasVideo) {
                pillText.setText("等待视频…");
            } else {
                String rate;
                if (declared > 0) {
                    rate = "码率 " + formatRateShort(declared, mbs);
                } else if (measured > 0) {
                    rate = "下载 " + formatRateShort(measured, mbs);
                } else {
                    rate = "—";
                }
                pillText.setText(sizeLabel + " · " + rate);
            }
        }
    }

    private static String formatRate(double bits, boolean mbs) {
        return mbs
                ? String.format(Locale.US, "%.2f MB/s", bits / 8_000_000d)
                : String.format(Locale.US, "%.2f Mbps", bits / 1_000_000d);
    }

    private static String formatRateShort(double bits, boolean mbs) {
        return mbs
                ? String.format(Locale.US, "%.1fMB/s", bits / 8_000_000d)
                : String.format(Locale.US, "%.1fMbps", bits / 1_000_000d);
    }

    private void toggleUnit() {
        boolean current = unitOverride != null ? unitOverride : Cfg.unitMbs();
        unitOverride = !current;
        render(probe.snapshot());
    }

    private static String resolutionLabel(int w, int h) {
        int shortSide = Math.min(w, h);
        if (shortSide >= 2160) {
            return "4K";
        }
        if (shortSide >= 1440) {
            return "2K";
        }
        if (shortSide >= 1080) {
            return "1080p";
        }
        if (shortSide >= 720) {
            return "720p";
        }
        if (shortSide >= 540) {
            return "540p";
        }
        if (shortSide >= 480) {
            return "480p";
        }
        if (shortSide >= 360) {
            return "360p";
        }
        return shortSide + "p";
    }

    private void toggleCollapsed() {
        applyCollapsed(!collapsed, true);
    }

    /** Called from the key hook: true when this event was the second DPAD_CENTER press. */
    public boolean onDpadDoublePress(KeyEvent event) {
        if (root == null || hidden || root.getParent() == null || root.getVisibility() != View.VISIBLE) {
            return false;
        }
        if (event.getAction() != KeyEvent.ACTION_DOWN) {
            return false;
        }
        int code = event.getKeyCode();
        if (code != KeyEvent.KEYCODE_DPAD_CENTER && code != KeyEvent.KEYCODE_ENTER) {
            return false;
        }
        long now = SystemClock.elapsedRealtime();
        boolean second = now - lastDpadAt < 450L;
        lastDpadAt = second ? 0L : now;
        if (second) {
            toggleCollapsed();
        }
        return second;
    }

    private void applyCollapsed(boolean collapse, boolean animate) {
        if (card == null || badge == null) {
            return;
        }
        collapsed = collapse;
        View show = collapse ? badge : card;
        View hide = collapse ? card : badge;
        if (!animate) {
            show.setVisibility(View.VISIBLE);
            show.setAlpha(1f);
            show.setScaleX(1f);
            show.setScaleY(1f);
            hide.setVisibility(View.GONE);
            return;
        }
        hide.animate().alpha(0f).scaleX(0.94f).scaleY(0.94f).setDuration(110)
                .withEndAction(() -> {
                    hide.setVisibility(View.GONE);
                    hide.setAlpha(1f);
                    hide.setScaleX(1f);
                    hide.setScaleY(1f);
                }).start();
        show.setVisibility(View.VISIBLE);
        show.setAlpha(0f);
        show.setScaleX(0.9f);
        show.setScaleY(0.9f);
        show.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(160)
                .setInterpolator(new DecelerateInterpolator()).start();
    }

    private void hideForSession() {
        hidden = true;
        final FrameLayout view = root;
        if (view == null) {
            return;
        }
        view.animate().alpha(0f).setDuration(130L).withEndAction(() -> {
            view.setAlpha(1f);
            if (view.getParent() instanceof ViewGroup) {
                ((ViewGroup) view.getParent()).removeView(view);
            }
        }).start();
    }

    private static int dp(Context ctx, float value) {
        return Math.round(value * ctx.getResources().getDisplayMetrics().density);
    }
}
