package com.yq.dyprobe;

import android.content.SharedPreferences;

import io.github.libxposed.api.XposedInterface;

/**
 * Settings shared between the module app and the hooked process.
 *
 * <p>The app writes plain {@link SharedPreferences} named {@link #GROUP}; LSPosed mirrors them and
 * hands a read-only copy to the hooked process through
 * {@link XposedInterface#getRemotePreferences(String)}.</p>
 */
public final class Cfg {
    public static final String GROUP = "hud";

    public static final String K_ENABLED = "enabled";
    public static final String K_CODEC = "show_codec";
    public static final String K_MEASURED = "show_measured";
    public static final String K_DECODER = "show_decoder";
    public static final String K_COMPACT = "compact";
    public static final String K_UNIT_MB = "unit_mbs";
    public static final String K_FPS = "fps_meter";

    private static volatile Snap snap = Snap.DEFAULTS;

    private Cfg() {
    }

    public static void init(XposedInterface xp) {
        try {
            SharedPreferences prefs = xp.getRemotePreferences(GROUP);
            snap = read(prefs);
            prefs.registerOnSharedPreferenceChangeListener((sp, key) -> snap = read(prefs));
        } catch (Throwable ignored) {
            snap = Snap.DEFAULTS;
        }
    }

    public static boolean enabled() {
        return snap.enabled;
    }

    public static boolean showCodec() {
        return snap.codec;
    }

    public static boolean showMeasured() {
        return snap.measured;
    }

    public static boolean showDecoder() {
        return snap.decoder;
    }

    public static boolean compact() {
        return snap.compact;
    }

    /** true = count rendered frames for the measured fps (default). */
    public static boolean showFps() {
        return snap.fps;
    }
    /** true = show MB/s, false (default) = show Mbps. */
    public static boolean unitMbs() {
        return snap.unitMbs;
    }

    private static Snap read(SharedPreferences p) {
        if (p == null) {
            return Snap.DEFAULTS;
        }
        try {
            return new Snap(
                    p.getBoolean(K_ENABLED, true),
                    p.getBoolean(K_CODEC, true),
                    p.getBoolean(K_MEASURED, true),
                    p.getBoolean(K_DECODER, true),
                    p.getBoolean(K_COMPACT, false),
                    p.getBoolean(K_UNIT_MB, false),
                    p.getBoolean(K_FPS, true));
        } catch (Throwable ignored) {
            return Snap.DEFAULTS;
        }
    }

    private static final class Snap {
        static final Snap DEFAULTS = new Snap(true, true, true, true, false, false, true);

        final boolean enabled;
        final boolean codec;
        final boolean measured;
        final boolean decoder;
        final boolean compact;
        final boolean unitMbs;
        final boolean fps;

        Snap(boolean enabled, boolean codec, boolean measured, boolean decoder, boolean compact,
             boolean unitMbs, boolean fps) {
            this.enabled = enabled;
            this.codec = codec;
            this.measured = measured;
            this.decoder = decoder;
            this.compact = compact;
            this.unitMbs = unitMbs;
            this.fps = fps;
        }
    }
}
