package com.yq.dyprobe;

import android.media.MediaCodec;
import android.media.MediaFormat;
import android.os.SystemClock;

/** Central, thread-safe store for the facts collected by every hook. */
public final class Probe {
    private static final Probe INSTANCE = new Probe();

    private final Facts facts = new Facts();
    private MediaCodec factsCodec;


    private final java.util.Map<MediaCodec, Boolean> videoCodecs =
            java.util.Collections.synchronizedMap(new java.util.WeakHashMap<MediaCodec, Boolean>());

    /** Remembers which MediaCodec instances decode video, so release() can clear the HUD. */
    public void markVideoCodec(MediaCodec codec) {
        if (codec != null) {
            videoCodecs.put(codec, Boolean.TRUE);
        }
    }

    public boolean isVideoCodec(MediaCodec codec) {
        return codec != null && videoCodecs.containsKey(codec);
    }
    private final Object idleLock = new Object();
    private boolean idle = true;
    private long idleSince = SystemClock.elapsedRealtime();

    private Probe() {
    }

    public static Probe get() {
        return INSTANCE;
    }

    public synchronized Facts snapshot() {
        return facts.copy();
    }


    /** True once no decoder has been configured for {@code ms} after the last release. */
    public boolean isIdleFor(long ms) {
        synchronized (idleLock) {
            return idle && SystemClock.elapsedRealtime() - idleSince >= ms;
        }
    }

    private void markActive() {
        synchronized (idleLock) {
            idle = false;
        }
    }

    /**
     * The player released its decoder (leaving the player screen). Drop the last clip's numbers so
     * the HUD cannot keep showing a video that is no longer playing.
     */
    public void onVideoCodecReleased(MediaCodec codec) {
        BitrateMeter.get().onCodecReleased(codec);
        boolean active;
        synchronized (this) {
            // A warm phone-feed player can release its decoder while another one is playing;
            // only the decoder that supplied the HUD clears it.
            active = codec == null || codec == factsCodec;
            if (active) {
                facts.reset();
                factsCodec = null;
            }
        }
        if (active) {
            synchronized (idleLock) {
                idle = true;
                idleSince = SystemClock.elapsedRealtime();
            }
        }
    }

    /** MediaCodec.configure(): the most trustworthy source for codec and coded resolution. */
    public synchronized void onCodecConfigured(MediaCodec codec, MediaFormat format) {
        if (format == null) {
            return;
        }
        try {
            String mime = string(format, MediaFormat.KEY_MIME);
            if (mime != null && !Codec.isVideoMime(mime)) {
                return;
            }

            int w = integer(format, MediaFormat.KEY_WIDTH, 0);
            int h = integer(format, MediaFormat.KEY_HEIGHT, 0);
            int cropLeft = integer(format, "crop-left", -1);
            int cropRight = integer(format, "crop-right", -1);
            int cropTop = integer(format, "crop-top", -1);
            int cropBottom = integer(format, "crop-bottom", -1);
            if (cropLeft >= 0 && cropRight > cropLeft) {
                w = cropRight - cropLeft + 1;
            }
            if (cropTop >= 0 && cropBottom > cropTop) {
                h = cropBottom - cropTop + 1;
            }

            int declared = integer(format, MediaFormat.KEY_BIT_RATE, 0);
            String name = null;
            try {
                name = codec.getName();
            } catch (Throwable ignored) {
            }

            long now = SystemClock.elapsedRealtime();
            boolean resolutionChanged = w > 0 && h > 0
                    && (facts.width > 0 && (w != facts.width || h != facts.height));

            if (resolutionChanged && now - facts.at > 3_000L) {
                // A new clip started and the previous bitrate no longer applies.
                facts.bitrate = 0;
                facts.gear = "";
                facts.source = "";
            }

            if (w > 0) {
                facts.width = w;
            }
            if (h > 0) {
                facts.height = h;
            }
            if (declared > 0) {
                facts.bitrate = declared;
                facts.source = "MediaCodec";
            }
            if (mime != null && !mime.isEmpty()) {
                facts.mime = mime;
            }
            if (Codec.isVideoMime(mime)) {
                markVideoCodec(codec);
                factsCodec = codec;
                BitrateMeter.get().register(codec);
            }
            if (name != null && !name.isEmpty()) {
                facts.decoder = name;
            }
            facts.at = now;
            markActive();
        } catch (Throwable ignored) {
        }
    }

    /** ExoPlayer / Media3 Format objects carry the declared bitrate when the source is a manifest. */
    public synchronized void onPlayerFormat(int w, int h, int bitrate, String mime, String codecs, String gear) {
        try {
            if (w <= 0 || h <= 0) {
                return;
            }
            int prevWidth = facts.width;
            int prevHeight = facts.height;
            facts.width = w;
            facts.height = h;
            if ((prevWidth != w || prevHeight != h) && bitrate <= 0) {
                facts.bitrate = 0;
            }
            if (bitrate > 0) {
                facts.bitrate = bitrate;
                facts.source = "ExoPlayer";
            }
            if (mime != null && !mime.isEmpty()) {
                facts.mime = mime;
            }
            if (codecs != null && !codecs.isEmpty()) {
                facts.codecs = codecs;
            }
            if (gear != null && !gear.isEmpty()) {
                facts.gear = gear;
            }
            facts.at = SystemClock.elapsedRealtime();
            markActive();
        } catch (Throwable ignored) {
        }
    }

    /** Bitrate reported by a player-internal getter (VideoEngine / VideoInfo). */
    public synchronized void onDeclaredBitrate(int bitrate, String source) {
        try {
            if (bitrate < 10_000 || bitrate > 500_000_000) {
                return;
            }
            facts.bitrate = bitrate;
            facts.source = source == null ? "engine" : source;
            facts.at = SystemClock.elapsedRealtime();
        } catch (Throwable ignored) {
        }
    }

    /** Player-internal width getter. MediaCodec refines this value a moment later. */
    public synchronized void onEngineWidth(int w) {
        try {
            if (w >= 64 && w <= 8000) {
                facts.width = w;
            }
        } catch (Throwable ignored) {
        }
    }

    /** Player-internal height getter. MediaCodec refines this value a moment later. */
    public synchronized void onEngineHeight(int h) {
        try {
            if (h >= 64 && h <= 8000) {
                facts.height = h;
            }
        } catch (Throwable ignored) {
        }
    }

    private static String string(MediaFormat format, String key) {
        try {
            if (format.containsKey(key)) {
                return format.getString(key);
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static int integer(MediaFormat format, String key, int def) {
        try {
            if (format.containsKey(key)) {
                return format.getInteger(key);
            }
        } catch (Throwable ignored) {
        }
        return def;
    }
}
