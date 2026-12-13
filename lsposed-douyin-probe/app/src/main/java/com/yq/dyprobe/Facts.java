package com.yq.dyprobe;

/**
 * Immutable-ish snapshot of what the player is currently decoding.
 * Bitrates are always bits per second.
 */
public final class Facts {
    public int width;
    public int height;
    public int fps;
    public int bitrate;        // declared bitrate, 0 = unknown
    public String mime = "";   // video/avc, video/hevc, video/dolby-vision, video/av01 ...
    public String codecs = ""; // avc1.640028, hvc1.1.6.L120.90 ...
    public String decoder = "";// MediaCodec component name
    public String gear = "";   // quality tier name, when the player exposes one
    public String source = ""; // where the bitrate came from (debug aid)
    public long at;            // SystemClock.elapsedRealtime() of the last update

    public Facts copy() {
        Facts f = new Facts();
        f.width = width;
        f.height = height;
        f.fps = fps;
        f.bitrate = bitrate;
        f.mime = mime;
        f.codecs = codecs;
        f.decoder = decoder;
        f.gear = gear;
        f.source = source;
        f.at = at;
        return f;
    }

    public boolean hasVideo() {
        return width > 0 && height > 0;
    }

    /** Back to "nothing playing", used when the player releases its decoder. */
    public void reset() {
        width = 0;
        height = 0;
        fps = 0;
        bitrate = 0;
        mime = "";
        codecs = "";
        decoder = "";
        gear = "";
        source = "";
        at = 0L;
    }
}
