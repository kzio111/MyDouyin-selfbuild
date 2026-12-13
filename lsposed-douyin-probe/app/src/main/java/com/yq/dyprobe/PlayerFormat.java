package com.yq.dyprobe;

import java.lang.reflect.Field;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Reads the video track fields out of an ExoPlayer / Media3 {@code Format} instance. */
public final class PlayerFormat {
    private static final Map<String, Field> FIELDS = new ConcurrentHashMap<>();

    private PlayerFormat() {
    }

    public static void sniff(Object format) {
        if (format == null) {
            return;
        }
        try {
            int width = integer(format, "width");
            int height = integer(format, "height");
            if (width <= 0 || height <= 0) {
                return; // audio / subtitle track
            }
            String mime = text(format, "sampleMimeType");
            if (mime != null && !mime.isEmpty() && !Codec.isVideoMime(mime)) {
                return;
            }
            String gear = text(format, "label");
            if (gear == null || gear.isEmpty()) {
                gear = text(format, "id");
            }
            Probe.get().onPlayerFormat(
                    width,
                    height,
                    integer(format, "bitrate"),
                    number(format, "frameRate"),
                    mime,
                    text(format, "codecs"),
                    gear);
        } catch (Throwable ignored) {
        }
    }

    private static Field field(Class<?> type, String name) {
        String key = type.getName() + '#' + name;
        Field cached = FIELDS.get(key);
        if (cached != null) {
            return cached;
        }
        Class<?> cursor = type;
        while (cursor != null && cursor != Object.class) {
            try {
                Field f = cursor.getDeclaredField(name);
                f.setAccessible(true);
                FIELDS.put(key, f);
                return f;
            } catch (Throwable ignored) {
                cursor = cursor.getSuperclass();
            }
        }
        return null;
    }

    private static int integer(Object target, String name) {
        try {
            Field f = field(target.getClass(), name);
            if (f == null) {
                return 0;
            }
            Object value = f.get(target);
            return value instanceof Integer ? (Integer) value : 0;
        } catch (Throwable ignored) {
            return 0;
        }
    }

    private static String text(Object target, String name) {
        try {
            Field f = field(target.getClass(), name);
            if (f == null) {
                return null;
            }
            Object value = f.get(target);
            return value instanceof CharSequence ? value.toString() : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static int number(Object target, String name) {
        try {
            Field f = field(target.getClass(), name);
            if (f == null) {
                return 0;
            }
            Object value = f.get(target);
            if (value instanceof Number) {
                float v = ((Number) value).floatValue();
                return v > 0.5f && v < 241f ? Math.round(v) : 0;
            }
            return 0;
        } catch (Throwable ignored) {
            return 0;
        }
    }
}
