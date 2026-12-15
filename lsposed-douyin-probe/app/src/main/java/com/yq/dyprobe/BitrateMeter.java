package com.yq.dyprobe;

import android.media.MediaCodec;

/**
 * Measures the bitrate of the video elementary stream from the encoded sample sizes the player
 * queues into the decoder. Works for progressive MP4, HLS and DASH alike, and does not depend on
 * the player's (possibly obfuscated) class names or on container metadata.
 */
public final class BitrateMeter {
    private static final BitrateMeter INSTANCE = new BitrateMeter();

    public static BitrateMeter get() {
        return INSTANCE;
    }

    private long firstPtsUs = -1L;
    private long lastPtsUs = -1L;
    private long totalBytes = 0L;
    private double bps = 0d;

    private BitrateMeter() {
    }

    public synchronized void reset() {
        firstPtsUs = -1L;
        lastPtsUs = -1L;
        totalBytes = 0L;
        bps = 0d;
    }

    public synchronized void onSample(MediaCodec codec, int size, long ptsUs) {
        if (size <= 0 || ptsUs < 0L) {
            return;
        }
        if (firstPtsUs < 0L || ptsUs + 500_000L < lastPtsUs) {
            // first sample, or the timeline jumped backwards (seek / new clip): start over
            firstPtsUs = ptsUs;
            lastPtsUs = ptsUs;
            totalBytes = 0L;
        }
        totalBytes += size;
        lastPtsUs = ptsUs;
        long spanUs = lastPtsUs - firstPtsUs;
        if (spanUs >= 500_000L) {
            bps = totalBytes * 8d * 1_000_000d / spanUs;
        }
    }

    public synchronized double bps() {
        return bps;
    }
}
