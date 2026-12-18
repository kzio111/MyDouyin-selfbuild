package com.yq.dyprobe;

import android.media.MediaCodec;
import android.os.SystemClock;
import android.util.Log;

import java.util.Map;
import java.util.WeakHashMap;

/**
 * Measures the video bitrate from the encoded sample sizes the player queues into each decoder.
 *
 * <p>Per decoder: bitrate = sum(sample bytes after the window start) * 8 / (max PTS - window
 * start PTS), so the first frame's bytes are not paired with a duration it does not cover.
 * A phone feed keeps several warm ExoPlayers; every decoder has its own window and the HUD
 * reports the decoder that received a sample most recently (the one actually playing), not
 * whichever was configured last.</p>
 */
public final class BitrateMeter {
    private static final BitrateMeter INSTANCE = new BitrateMeter();
    private static final String TAG = "DyProbe";

    public static BitrateMeter get() {
        return INSTANCE;
    }

    private static final class State {
        long windowStartPtsUs = -1L;
        long maxPtsUs = -1L;
        long windowBytes = 0L;
        int windowSamples = 0;
        long lastSampleAt = 0L;
        double bps = 0d;
    }

    private final Map<MediaCodec, State> states = new WeakHashMap<>();

    private BitrateMeter() {
    }

    /** A video codec was configured: start measuring it from scratch. */
    public synchronized void register(MediaCodec c) {
        if (c == null) {
            return;
        }
        states.put(c, new State());
        try {
            Log.i(TAG, "bitrate meter -> " + c.getName());
        } catch (Throwable ignored) {
        }
    }

    public synchronized void onCodecReleased(MediaCodec c) {
        if (c != null) {
            states.remove(c);
        }
    }

    public synchronized void onSample(MediaCodec c, int size, long ptsUs) {
        if (c == null || size <= 0 || ptsUs < 0L) {
            return;
        }
        State s = states.get(c);
        if (s == null) {
            s = new State();
            states.put(c, s);
        }
        s.lastSampleAt = SystemClock.elapsedRealtime();
        if (s.windowStartPtsUs < 0L) {
            s.windowStartPtsUs = ptsUs;
            s.maxPtsUs = ptsUs;
            s.windowBytes = 0L;
            s.windowSamples = 0;
            return;
        }
        if (ptsUs + 500_000L < s.maxPtsUs || ptsUs > s.maxPtsUs + 2_000_000L) {
            // Timeline jumped (seek / loop / new clip): start a fresh window.
            Log.i(TAG, "bitrate window reset: pts=" + ptsUs + " max=" + s.maxPtsUs);
            s.windowStartPtsUs = ptsUs;
            s.maxPtsUs = ptsUs;
            s.windowBytes = 0L;
            s.windowSamples = 0;
            s.bps = 0d;
            return;
        }
        if (ptsUs > s.maxPtsUs) {
            s.maxPtsUs = ptsUs;
        }
        s.windowBytes += size;
        s.windowSamples++;
        long spanUs = s.maxPtsUs - s.windowStartPtsUs;
        if (spanUs >= 1_000_000L) {
            s.bps = s.windowBytes * 8d * 1_000_000d / spanUs;
            String name;
            try {
                name = c.getName();
            } catch (Throwable t) {
                name = "codec";
            }
            Log.i(TAG, "bitrate window: " + Math.round(s.bps / 1000d) + " kbps (" + s.windowBytes
                    + " B / " + (spanUs / 1000L) + " ms, " + s.windowSamples + " samples) " + name);
            s.windowStartPtsUs = s.maxPtsUs;
            s.windowBytes = 0L;
            s.windowSamples = 0;
        }
    }

    /** Bitrate of the decoder that most recently received samples (within the last 3 s). */
    public synchronized double bps() {
        long now = SystemClock.elapsedRealtime();
        double best = 0d;
        long bestAt = 0L;
        for (State s : states.values()) {
            if (s.lastSampleAt == 0L || now - s.lastSampleAt > 3_000L) {
                continue;
            }
            if (s.lastSampleAt > bestAt) {
                bestAt = s.lastSampleAt;
                best = s.bps;
            }
        }
        return best;
    }
}