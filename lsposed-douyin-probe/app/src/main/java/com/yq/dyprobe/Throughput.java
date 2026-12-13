package com.yq.dyprobe;

import android.net.TrafficStats;
import android.os.Process;
import android.os.SystemClock;

/**
 * Process-wide receive rate, smoothed with an EMA.
 *
 * <p>Douyin short videos are progressive MP4 over HTTP, and neither the container nor
 * {@code MediaFormat} carries a bitrate for them. The network rate is therefore the honest
 * fallback: while a video plays it is dominated by that video's own download.</p>
 */
public final class Throughput {
    private long lastBytes = -1L;
    private long lastAt = 0L;
    private double ema = 0d;

    public synchronized void sample() {
        try {
            long now = SystemClock.elapsedRealtime();
            long bytes = TrafficStats.getUidRxBytes(Process.myUid());
            if (bytes <= 0L) {
                return;
            }
            if (lastBytes >= 0L && now > lastAt) {
                double dt = (now - lastAt) / 1000d;
                double bps = (bytes - lastBytes) * 8d / dt;
                if (bps >= 0d && bps < 2_000_000_000d) {
                    ema = ema <= 0d ? bps : ema * 0.55d + bps * 0.45d;
                }
            }
            lastBytes = bytes;
            lastAt = now;
        } catch (Throwable ignored) {
            // TrafficStats may be unsupported on some devices; the HUD then just shows "—".
        }
    }

    public synchronized double bps() {
        return ema;
    }

    public synchronized void reset() {
        lastBytes = -1L;
        lastAt = 0L;
        ema = 0d;
    }
}
