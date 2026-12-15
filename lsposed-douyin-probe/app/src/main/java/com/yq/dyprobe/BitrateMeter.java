package com.yq.dyprobe;

import android.media.MediaCodec;
import android.util.Log;

/**
 * Measures the video bitrate from the encoded sample sizes the player queues into the decoder.
 *
 * <p>For a window of samples, bitrate = sum(sample bytes) * 8 / (last presentation time -
 * first presentation time), counting only samples after the window's start so the first frame's
 * bytes are not paired with a duration it does not cover. Samples from other codecs (a preloading
 * player, audio) are ignored, and a jump in the timeline starts a fresh window.</p>
 */
public final class BitrateMeter {
    private static final BitrateMeter INSTANCE = new BitrateMeter();

    public static BitrateMeter get() {
        return INSTANCE;
    }

    private static final String TAG = "DyProbe";

    private MediaCodec codec;
    private long windowStartPtsUs = -1L;
    private long maxPtsUs = -1L;
    private long windowBytes = 0L;
    private int windowSamples = 0;
    private double bps = 0d;

    private BitrateMeter() {
    }

    /** A new video codec was configured: only its samples are counted from now on. */
    public synchronized void setCodec(MediaCodec c) {
        codec = c;
        clearWindow();
        try {
            Log.i(TAG, "bitrate meter -> " + (c == null ? "null" : c.getName()));
        } catch (Throwable ignored) {
        }
    }

    public synchronized void onCodecReleased(MediaCodec c) {
        if (c == null || c == codec) {
            codec = null;
            clearWindow();
        }
    }

    private void clearWindow() {
        windowStartPtsUs = -1L;
        maxPtsUs = -1L;
        windowBytes = 0L;
        windowSamples = 0;
        bps = 0d;
    }

    public synchronized void onSample(MediaCodec c, int size, long ptsUs) {
        if (c == null || c != codec || size <= 0 || ptsUs < 0L) {
            return;
        }
        if (windowStartPtsUs < 0L) {
            windowStartPtsUs = ptsUs;
            maxPtsUs = ptsUs;
            windowBytes = 0L;
            windowSamples = 0;
            return;
        }
        if (ptsUs + 500_000L < maxPtsUs || ptsUs > maxPtsUs + 2_000_000L) {
            // Timeline jumped (seek / loop / new clip): start a fresh window.
            Log.i(TAG, "bitrate window reset: pts=" + ptsUs + " max=" + maxPtsUs);
            windowStartPtsUs = ptsUs;
            maxPtsUs = ptsUs;
            windowBytes = 0L;
            windowSamples = 0;
            bps = 0d;
            return;
        }
        if (ptsUs > maxPtsUs) {
            maxPtsUs = ptsUs;
        }
        windowBytes += size;
        windowSamples++;
        long spanUs = maxPtsUs - windowStartPtsUs;
        if (spanUs >= 1_000_000L) {
            bps = windowBytes * 8d * 1_000_000d / spanUs;
            try {
                Log.i(TAG, "bitrate window: " + Math.round(bps / 1000d) + " kbps (" + windowBytes + " B / " + (spanUs / 1000L) + " ms, " + windowSamples + " samples)");
            } catch (Throwable ignored) {
            }
            windowStartPtsUs = maxPtsUs;
            windowBytes = 0L;
            windowSamples = 0;
        }
    }

    public synchronized double bps() {
        return bps;
    }
}