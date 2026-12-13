package com.yq.dyprobe;

import android.media.MediaCodec;
import android.os.SystemClock;

import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Counts decoded video frames per second. Streams without container metadata often carry no
 * frame rate at all, so the HUD measures it from the decoder output instead of showing "—".
 */
public final class FpsMeter {
    private static final FpsMeter INSTANCE = new FpsMeter();

    public static FpsMeter get() {
        return INSTANCE;
    }

    private final Map<MediaCodec, Boolean> videoCodecs =
            Collections.synchronizedMap(new WeakHashMap<MediaCodec, Boolean>());

    private long windowStart;
    private long lastFrameAt;
    private int frames;
    private double ema;

    private FpsMeter() {
    }

    public void markVideo(MediaCodec codec) {
        if (codec != null) {
            videoCodecs.put(codec, Boolean.TRUE);
        }
    }

    public boolean isVideo(MediaCodec codec) {
        return codec != null && videoCodecs.containsKey(codec);
    }

    public void onFrame(MediaCodec codec) {
        if (codec == null || !videoCodecs.containsKey(codec)) {
            return;
        }
        synchronized (this) {
            long now = SystemClock.elapsedRealtime();
            if (windowStart == 0L) {
                windowStart = now;
            }
            frames++;
            lastFrameAt = now;
            long span = now - windowStart;
            if (span >= 1000L) {
                double fps = frames * 1000d / span;
                ema = ema <= 0d ? fps : ema * 0.6d + fps * 0.4d;
                frames = 0;
                windowStart = now;
            }
        }
    }

    public synchronized double fps() {
        if (lastFrameAt == 0L) {
            return 0d;
        }
        if (SystemClock.elapsedRealtime() - lastFrameAt > 2500L) {
            ema = 0d;
            return 0d;
        }
        return ema;
    }

    public synchronized void reset() {
        windowStart = 0L;
        lastFrameAt = 0L;
        frames = 0;
        ema = 0d;
    }
}
