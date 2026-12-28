package com.liskovsoft.sharedutils.okhttp;

import java.util.Arrays;

/**
 * JNI lifecycle wrapper for the embedded native ciadpi (hufrea/byedpi @ 306b65d4, MIT) DPI bypass
 * engine. Runs strictly on a local loopback ephemeral port (127.0.0.1:0) with zero root, zero
 * Android VpnService permission, and zero external servers.
 */
public final class NativeCiadpi {
    private static final String TAG = "AntiBlock";

    private static final boolean sAvailable;
    private static volatile int sPort = -1;
    private static volatile String sActiveStrategyId = AntiBlockStrategies.defaultStrategy().id;
    private static volatile String[] sActiveArgs = AntiBlockStrategies.defaultStrategy().getArgs();
    private static volatile boolean sUseNative = AntiBlockStrategies.defaultStrategy().useNativeCiadpi;
    private static Thread sLoopThread;

    static {
        boolean loaded = false;
        try {
            System.loadLibrary("ciadpi");
            loaded = true;
        } catch (UnsatisfiedLinkError e) {
            safeLog("NativeCiadpi unavailable: " + e.getMessage());
        }
        sAvailable = loaded;
    }

    private NativeCiadpi() {
    }

    private static native int nativeCreateSocket(String[] args);

    private static native int nativeStartLoop();

    private static native void nativeStop();

    private static native int nativeProbeInboundTtl(String ipv4);

    public static int probeInboundTtl(String ipv4) {
        if (!sAvailable || ipv4 == null || ipv4.isEmpty()) {
            return -1;
        }
        try {
            return nativeProbeInboundTtl(ipv4);
        } catch (Throwable t) {
            safeLog("NativeCiadpi probeInboundTtl failed: " + t.getMessage());
            return -1;
        }
    }

    private static void safeLog(String msg) {
        try {
            android.util.Log.i(TAG, msg);
        } catch (Throwable ignored) {
            System.out.println("[" + TAG + "] " + msg);
        }
    }

    public static boolean isAvailable() {
        return sAvailable;
    }

    public static int getActivePort() {
        return sPort;
    }

    public static boolean isRunning() {
        return sPort > 0;
    }

    public static String getConfiguredStrategyId() {
        return sActiveStrategyId;
    }

    public static boolean isNativeConfigured() {
        return sUseNative;
    }

    public static synchronized void setConfiguredStrategy(String strategyId) {
        AntiBlockStrategies.Strategy s = AntiBlockStrategies.byId(strategyId);
        boolean changed = !s.id.equals(sActiveStrategyId)
                || sUseNative != s.useNativeCiadpi
                || !Arrays.equals(sActiveArgs, s.getArgs());
        sActiveStrategyId = s.id;
        sUseNative = s.useNativeCiadpi;
        sActiveArgs = s.getArgs();

        if (!changed) {
            return;
        }
        if (!sUseNative) {
            stop();
        } else if (isRunning()) {
            restartWithArgs(sActiveArgs);
        }
    }

    public static synchronized int ensureStarted() {
        return ensureStartedForConfiguredStrategy();
    }

    public static synchronized int ensureStartedForConfiguredStrategy() {
        if (!sUseNative) {
            if (isRunning()) {
                stop();
            }
            return -1;
        }
        return ensureStarted(sActiveArgs);
    }

    public static synchronized int ensureStarted(String[] args) {
        if (sPort > 0) {
            return sPort;
        }
        if (!sAvailable) {
            return -1;
        }
        if (sLoopThread != null && sLoopThread.isAlive()) {
            stopLoopLocked();
        }
        String[] effective = (args != null && args.length > 0) ? args : AntiBlockStrategies.defaultStrategy().getArgs();
        int port;
        try {
            port = nativeCreateSocket(effective);
        } catch (Throwable t) {
            safeLog("NativeCiadpi create failed: " + t.getMessage());
            return -1;
        }
        if (port <= 0) {
            safeLog("NativeCiadpi bind failed (port=" + port + ")");
            return -1;
        }
        sActiveArgs = Arrays.copyOf(effective, effective.length);
        sPort = port;
        Thread t = new Thread(() -> {
            try {
                nativeStartLoop();
            } catch (Throwable err) {
                safeLog("NativeCiadpi loop error: " + err.getMessage());
            } finally {
                sPort = -1;
            }
        }, "ciadpi-loop");
        t.setDaemon(true);
        sLoopThread = t;
        t.start();
        safeLog("NativeCiadpi started on 127.0.0.1:" + port + " (strategy=" + sActiveStrategyId + ")");
        return port;
    }

    public static synchronized int restartWithArgs(String[] args) {
        stop();
        if (args == null || args.length == 0) {
            return -1;
        }
        return ensureStarted(args);
    }

    public static synchronized int restartForConfiguredStrategy() {
        stop();
        if (!sUseNative) {
            return -1;
        }
        return ensureStarted(sActiveArgs);
    }

    public static synchronized void stop() {
        stopLoopLocked();
        safeLog("NativeCiadpi stopped");
    }

    private static void stopLoopLocked() {
        Thread t = sLoopThread;
        int port = sPort;
        if (port <= 0 && (t == null || !t.isAlive())) {
            sPort = -1;
            sLoopThread = null;
            return;
        }
        try {
            nativeStop();
        } catch (Throwable tErr) {
            safeLog("NativeCiadpi stop error: " + tErr.getMessage());
        }
        if (t != null && t != Thread.currentThread()) {
            try {
                t.join(2000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        sLoopThread = null;
        sPort = -1;
    }
}
