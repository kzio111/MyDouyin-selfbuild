package com.yq.dyprobe;

import android.app.Activity;
import android.media.MediaCodec;
import android.media.MediaCrypto;
import android.media.MediaFormat;
import android.os.Process;
import android.util.Log;
import android.view.KeyEvent;
import android.view.Surface;

import androidx.annotation.NonNull;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;

import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;
import io.github.libxposed.api.XposedModuleInterface;

/**
 * Modern Xposed entry point (libxposed API 101+).
 *
 * <p>Three independent sources feed the HUD, so a missing hook never leaves it blank:</p>
 * <ol>
 *   <li>{@code MediaCodec.configure} → codec (H.264/H.265), coded resolution, decoder name</li>
 *   <li>ExoPlayer / Media3 {@code Format} objects → declared bitrate and {@code codecs} string</li>
 *   <li>ByteDance VideoEngine getters → engine-reported size / bitrate when available</li>
 * </ol>
 */
public final class ProbeModule extends XposedModule {
    static final String TAG = "DyProbe";
    /** The third-party MyDouyin player, including the API 22 legacy build. */
    static final String[] TARGETS = {"dev.margbug.mydouyin.tv", "dev.margbug.mydouyin.tv.legacy"};

    private static final int KIND_WIDTH = 0;
    private static final int KIND_HEIGHT = 1;
    private static final int KIND_BITRATE = 2;

    @Override
    public void onPackageReady(@NonNull XposedModuleInterface.PackageReadyParam param) {
        if (!isTarget(param.getPackageName())) {
            return;
        }
        log(Log.INFO, TAG, "load into " + param.getPackageName() + " pid=" + Process.myPid());

        ClassLoader loader;
        try {
            loader = param.getClassLoader();
        } catch (Throwable t) {
            loader = ProbeModule.class.getClassLoader();
        }
        try {
            Cfg.init(this);
        } catch (Throwable t) {
            log(Log.WARN, TAG, "remote preferences unavailable, using defaults", t);
        }

        hookResume();
        hookInstrumentation();
        hookViewRootKey();
        hookCodecConfigure();
        hookCodecInput();
        hookCodecRelease();
        hookFormatConstructors(loader, "com.google.android.exoplayer2.Format");
        hookFormatConstructors(loader, "androidx.media3.common.Format");

        hookIntGetter(loader, "com.ss.ttvideoengine.TTVideoEngine", "getVideoWidth", KIND_WIDTH);
        hookIntGetter(loader, "com.ss.ttvideoengine.TTVideoEngine", "getVideoHeight", KIND_HEIGHT);
        hookIntGetter(loader, "com.ss.ttvideoengine.TTVideoEngine", "getBitrate", KIND_BITRATE);
        hookIntGetter(loader, "com.ss.ttvideoengine.TTVideoEngine", "getCurrentBitrate", KIND_BITRATE);
        hookIntGetter(loader, "com.ss.ttvideoengine.model.VideoInfo", "getBitrate", KIND_BITRATE);
        hookIntGetter(loader, "com.ss.ttvideoengine.model.VideoInfo", "getVideoWidth", KIND_WIDTH);
        hookIntGetter(loader, "com.ss.ttvideoengine.model.VideoInfo", "getVideoHeight", KIND_HEIGHT);
    }

    private static boolean isTarget(String packageName) {
        for (String target : TARGETS) {
            if (target.equals(packageName)) {
                return true;
            }
        }
        return false;
    }

    /**
     * TV remotes have no touch screen. {@code ViewRootImpl.dispatchKeyEvent} sees every key before
     * the activity, so a double press of DPAD_CENTER can collapse the card there too.
     */
    private void hookViewRootKey() {
        try {
            Class<?> viewRoot = Class.forName("android.view.ViewRootImpl");
            Method dispatch = viewRoot.getDeclaredMethod("dispatchKeyEvent", KeyEvent.class);
            hook(dispatch)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        Object result = chain.proceed();
                        try {
                            Object arg = chain.getArg(0);
                            if (arg instanceof KeyEvent && Hud.get().onDpadDoublePress((KeyEvent) arg)) {
                                return true;
                            }
                        } catch (Throwable ignored) {
                        }
                        return result;
                    });
        } catch (Throwable t) {
            log(Log.WARN, TAG, "ViewRootImpl key hook failed", t);
        }
    }

    private void hookResume() {
        try {
            Method onResume = Activity.class.getDeclaredMethod("onResume");
            hook(onResume)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        Object result = chain.proceed();
                        try {
                            Object self = chain.getThisObject();
                            if (self instanceof Activity) {
                                Hud.get().attach((Activity) self);
                            }
                        } catch (Throwable ignored) {
                        }
                        return result;
                    });
        } catch (Throwable t) {
            log(Log.WARN, TAG, "Activity.onResume hook failed", t);
        }
    }

    /**
     * {@code Activity.onResume} is frequently overridden, and an override that never calls super
     * would hide the hook. {@code Instrumentation.callActivityOnResume} always runs first, so it is
     * the primary attach point; the onResume hook stays as a cheap second chance.
     */
    private void hookInstrumentation() {
        try {
            Class<?> instrumentation = Class.forName("android.app.Instrumentation");
            Method callActivityOnResume = instrumentation.getDeclaredMethod(
                    "callActivityOnResume", Activity.class);
            hook(callActivityOnResume)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        Object result = chain.proceed();
                        try {
                            Object arg = chain.getArg(0);
                            if (arg instanceof Activity) {
                                Hud.get().attach((Activity) arg);
                            }
                        } catch (Throwable ignored) {
                        }
                        return result;
                    });
        } catch (Throwable t) {
            log(Log.WARN, TAG, "Instrumentation hook failed", t);
        }
    }

    private void hookCodecConfigure() {
        try {
            Method configure = MediaCodec.class.getDeclaredMethod(
                    "configure", MediaFormat.class, Surface.class, MediaCrypto.class, int.class);
            hook(configure)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        Object result = chain.proceed();
                        try {
                            Object self = chain.getThisObject();
                            Object format = chain.getArg(0);
                            if (self instanceof MediaCodec && format instanceof MediaFormat) {
                                Probe.get().onCodecConfigured((MediaCodec) self, (MediaFormat) format);
                            }
                        } catch (Throwable ignored) {
                        }
                        return result;
                    });
        } catch (Throwable t) {
            log(Log.WARN, TAG, "MediaCodec.configure hook failed", t);
        }
    }

    private void hookFormatConstructors(ClassLoader loader, String className) {
        Class<?> type = load(loader, className);
        if (type == null) {
            return;
        }
        int hooked = 0;
        for (Constructor<?> ctor : type.getDeclaredConstructors()) {
            try {
                hook(ctor)
                        .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                        .intercept(chain -> {
                            Object result = chain.proceed();
                            try {
                                PlayerFormat.sniff(chain.getThisObject());
                            } catch (Throwable ignored) {
                            }
                            return result;
                        });
                hooked++;
            } catch (Throwable ignored) {
            }
        }
        log(Log.INFO, TAG, "hooked " + hooked + " constructor(s) of " + className);
    }

    /**
     * Media3/ExoPlayer releases its MediaCodecs when the player screen closes; that is the signal
     * to clear the HUD instead of leaving the previous clip's numbers on screen.
     */
    /**
     * Encoded video samples queued into the decoder: summing their sizes over the presentation
     * timeline gives the elementary stream bitrate, independent of player class names.
     */
    private void hookCodecInput() {
        try {
            Method queue = MediaCodec.class.getDeclaredMethod("queueInputBuffer",
                    int.class, int.class, int.class, long.class, int.class);
            hook(queue)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        Object result = chain.proceed();
                        try {
                            Object self = chain.getThisObject();
                            Object size = chain.getArg(2);
                            Object pts = chain.getArg(3);
                            if (self instanceof MediaCodec && size instanceof Integer && pts instanceof Long
                                    && Probe.get().isVideoCodec((MediaCodec) self)) {
                                BitrateMeter.get().onSample((MediaCodec) self, (Integer) size, (Long) pts);
                            }
                        } catch (Throwable ignored) {
                        }
                        return result;
                    });
        } catch (Throwable t) {
            log(Log.WARN, TAG, "MediaCodec.queueInputBuffer hook failed", t);
        }
    }

    private void hookCodecRelease() {
        try {
            Method release = MediaCodec.class.getDeclaredMethod("release");
            hook(release)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        Object self = chain.getThisObject();
                        Object result = chain.proceed();
                        try {
                            if (self instanceof MediaCodec && Probe.get().isVideoCodec((MediaCodec) self)) {
                                Probe.get().onVideoCodecReleased((MediaCodec) self);
                            }
                        } catch (Throwable ignored) {
                        }
                        return result;
                    });
        } catch (Throwable t) {
            log(Log.WARN, TAG, "MediaCodec.release hook failed", t);
        }
    }

    private void hookIntGetter(ClassLoader loader, String className, String methodName, int kind) {
        Class<?> type = load(loader, className);
        if (type == null) {
            return;
        }
        try {
            Method method = type.getDeclaredMethod(methodName);
            Class<?> ret = method.getReturnType();
            if (ret != int.class && ret != Integer.class) {
                return;
            }
            String source = className.substring(className.lastIndexOf('.') + 1);
            hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        Object result = chain.proceed();
                        try {
                            if (result instanceof Integer) {
                                int value = (Integer) result;
                                if (kind == KIND_BITRATE) {
                                    Probe.get().onDeclaredBitrate(value, source);
                                } else if (kind == KIND_WIDTH) {
                                    Probe.get().onEngineWidth(value);
                                } else {
                                    Probe.get().onEngineHeight(value);
                                }
                            }
                        } catch (Throwable ignored) {
                        }
                        return result;
                    });
        } catch (Throwable ignored) {
            // The class exists but that getter does not — nothing to hook.
        }
    }

    private static Class<?> load(ClassLoader loader, String name) {
        try {
            return Class.forName(name, false, loader);
        } catch (Throwable t) {
            return null;
        }
    }
}
