package com.yq.dyprobe;

import java.util.Locale;

/** MIME / codecs-string classification helpers. */
public final class Codec {
    private Codec() {
    }

    public static boolean isVideoMime(String mime) {
        return mime != null && mime.toLowerCase(Locale.US).startsWith("video/");
    }

    public static boolean isHevc(String mime, String codecs) {
        String m = mime == null ? "" : mime.toLowerCase(Locale.US);
        String c = codecs == null ? "" : codecs.toLowerCase(Locale.US);
        return m.contains("hevc") || m.contains("h265") || m.contains("h.265") || m.contains("bytevc1")
                || c.startsWith("hvc1") || c.startsWith("hev1")
                || c.startsWith("dvh") || c.startsWith("dvhe") || c.startsWith("dva");
    }

    public static boolean isDolbyVision(String mime, String codecs) {
        String m = mime == null ? "" : mime.toLowerCase(Locale.US);
        String c = codecs == null ? "" : codecs.toLowerCase(Locale.US);
        return m.contains("dolby") || c.startsWith("dv");
    }

    /** Human label: "H.264 · AVC", "H.265 · HEVC", ... */
    public static String label(String mime, String codecs) {
        String m = mime == null ? "" : mime.toLowerCase(Locale.US);
        String c = codecs == null ? "" : codecs.toLowerCase(Locale.US);
        if (isHevc(m, c)) {
            return isDolbyVision(m, c) ? "Dolby Vision · HEVC" : "H.265 · HEVC";
        }
        if (m.contains("avc") || c.startsWith("avc")) {
            return "H.264 · AVC";
        }
        if (m.contains("av01") || m.contains("av1")) {
            return "AV1";
        }
        if (m.contains("vp9")) {
            return "VP9";
        }
        if (m.contains("video/")) {
            return m.substring("video/".length()).toUpperCase(Locale.US);
        }
        return "未知";
    }

    /** Very short chip label: "H.265", "H.264", "AV1", "?" */
    public static String shortLabel(String mime, String codecs) {
        if (isHevc(mime, codecs)) {
            return "H.265";
        }
        String m = mime == null ? "" : mime.toLowerCase(Locale.US);
        String c = codecs == null ? "" : codecs.toLowerCase(Locale.US);
        if (m.contains("avc") || c.startsWith("avc")) {
            return "H.264";
        }
        if (m.contains("av01") || m.contains("av1")) {
            return "AV1";
        }
        if (m.contains("vp9")) {
            return "VP9";
        }
        return "?";
    }

    public static boolean isHardware(String decoderName) {
        if (decoderName == null) {
            return false;
        }
        String n = decoderName.toLowerCase(Locale.US);
        if (n.contains("google") || n.contains(".sw.") || n.startsWith("c2.android") || n.startsWith("omx.google")) {
            return false;
        }
        return n.startsWith("c2.") || n.startsWith("omx.") || n.contains("hardware");
    }

    public static String kind(String decoderName) {
        if (decoderName == null || decoderName.isEmpty()) {
            return "";
        }
        return isHardware(decoderName) ? "硬解" : "软解";
    }
}
