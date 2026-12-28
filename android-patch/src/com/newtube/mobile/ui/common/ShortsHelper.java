package com.newtube.mobile.ui.common;

import android.app.KeyguardManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;

import com.liskovsoft.sharedutils.okhttp.AntiBlockHook;

import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.util.Locale;

/**
 * Shorts-only helpers for faster loading under Anti-block and accurate Shorts
 * classification on the Home / For You feed.
 *
 * Intentionally decoupled from the regular video playback and bypass pipeline.
 */
public final class ShortsHelper {

    private ShortsHelper() {}

    /**
     * Returns true if a thumbnail URL matches unmistakable YouTube Shorts
     * vertical frame signatures.
     */
    public static boolean isShortsThumbnailUrl(String url) {
        if (url == null || url.isEmpty()) {
            return false;
        }
        String lower = url.toLowerCase(Locale.ROOT);
        return lower.contains("/shorts/")
                || lower.contains("/oardefault")
                || lower.contains("/oar1.")
                || lower.contains("/oar2.")
                || lower.contains("/oar3.")
                || lower.contains("/oar_")
                || lower.contains("/hq720_2.jpg");
    }

    /**
     * Returns true if a badge style, badge text, or content type indicates a Short.
     */
    public static boolean isShortsBadge(String value) {
        if (value == null || value.isEmpty()) {
            return false;
        }
        String upper = value.trim().toUpperCase(Locale.ROOT);
        return upper.contains("SHORTS") || "LOCKUP_CONTENT_TYPE_SHORT".equals(upper);
    }

    /**
     * Returns true if any structural field identifies a Video as a Short.
     */
    public static boolean isShortVideo(
            boolean alreadyShort,
            String badge,
            String cardImageUrl,
            String altCardImageUrl) {
        if (alreadyShort) {
            return true;
        }
        return isShortsBadge(badge)
                || isShortsThumbnailUrl(cardImageUrl)
                || isShortsThumbnailUrl(altCardImageUrl);
    }

    /**
     * Skips blocking extra Shorts feed/lookahead requests while Anti-block is ON
     * so the active Short gets full proxy socket and bandwidth capacity.
     */
    public static boolean shouldSkipExtraShortsCalls() {
        return AntiBlockHook.isEnabled();
    }

    /**
     * While Anti-block is ON, defer adjacent Short preloading until the active
     * Short reaches ExoPlayer STATE_READY (3); ShortsFeedController$1 already
     * invokes preloadAdjacentShorts() when STATE_READY fires.
     */
    public static boolean shouldPreloadAdjacentNow(int playbackState) {
        return !AntiBlockHook.isEnabled() || playbackState == 3;
    }

    /**
     * Returns true when it is safe to preload strictly the next Short (pos + 1)
     * without stealing bandwidth from the active Short on slow/bad Wi-Fi:
     *   - STATE_ENDED (4): always preload next.
     *   - STATE_READY (3): preload once finished loading (!isLoading) or buffered >= 95%.
     *   - Otherwise (IDLE / BUFFERING): always load current Short first.
     */
    public static boolean shouldPreloadNextShort(int playbackState, boolean isLoading, int bufferedPct) {
        if (playbackState == 4) {
            return true;
        }
        if (playbackState == 3) {
            return !isLoading || bufferedPct >= 95;
        }
        return false;
    }

    /**
     * Uses tighter buffer targets for Shorts players while Anti-block is ON so
     * playback starts faster and the preload player does not hoard 20s of data.
     */
    public static int shortsBufferMs(int stockMs, int antiBlockMs) {
        return AntiBlockHook.isEnabled() ? antiBlockMs : stockMs;
    }

    private static final long RETRY_COOLDOWN_MS = 15_000L;
    private static final long RETRY_WINDOW_MS = 20_000L;
    private static final int MAX_SHORT_RETRIES = 2;
    private static final int MAX_FEED_RETRIES = 2;

    private static volatile String sLastRetriedShortId = null;
    private static volatile long sLastShortRetryAtMs = 0L;
    private static volatile int sRetryShortCount = 0;

    private static volatile long sLastFeedRetryAtMs = 0L;
    private static volatile int sFeedRetryCount = 0;

    /**
     * Walks the causal chain (up to depth 8) looking for HTTP 403/410 or Forbidden markers.
     */
    public static boolean isHttpForbidden(Throwable t) {
        Throwable cur = t;
        for (int depth = 0; cur != null && depth < 8; depth++) {
            String cls = cur.getClass().getName();
            if (cls != null) {
                String lowerCls = cls.toLowerCase(Locale.ROOT);
                if (lowerCls.contains("403") || lowerCls.contains("410") || lowerCls.contains("forbidden")) {
                    return true;
                }
            }
            String msg = cur.getMessage();
            if (msg != null) {
                String lowerMsg = msg.toLowerCase(Locale.ROOT);
                if (lowerMsg.contains("403") || lowerMsg.contains("410") || lowerMsg.contains("forbidden")) {
                    return true;
                }
            }
            Throwable next = cur.getCause();
            if (next == cur) {
                break;
            }
            cur = next;
        }
        return false;
    }

    /**
     * Returns the next recovery action for a failed Short within a 20s window:
     *   1 -> evict format cache + mark route forbidden (if 403/410) or evict pooled connections + fresh load
     *   2 -> evict format cache + switchNextFormat() + evict pooled connections + fresh load
     *   0 -> retries exhausted, give up and hide buffering spinner
     */
    public static synchronized int nextShortRetryAction(String videoId, Throwable err) {
        if (videoId == null || videoId.isEmpty()) {
            return 0;
        }
        long now = System.currentTimeMillis();
        if (!videoId.equals(sLastRetriedShortId) || (now - sLastShortRetryAtMs) >= RETRY_WINDOW_MS) {
            sLastRetriedShortId = videoId;
            sRetryShortCount = 0;
        }
        sLastShortRetryAtMs = now;
        if (sRetryShortCount >= MAX_SHORT_RETRIES) {
            return 0;
        }
        sRetryShortCount++;
        return sRetryShortCount;
    }

    /**
     * Resets the retry counter for the given Short (e.g., when ExoPlayer reaches STATE_READY).
     */
    public static synchronized void clearShortRetry(String videoId) {
        if (videoId != null && videoId.equals(sLastRetriedShortId)) {
            sRetryShortCount = 0;
        }
    }

    /**
     * Allows at most one automatic playback retry per Short within the cooldown window.
     * Kept for backwards compatibility.
     */
    public static synchronized boolean shouldRetryShortPlayback(String videoId) {
        if (videoId == null || videoId.isEmpty()) {
            return false;
        }
        long now = System.currentTimeMillis();
        if (videoId.equals(sLastRetriedShortId) && (now - sLastShortRetryAtMs) < RETRY_COOLDOWN_MS) {
            return false;
        }
        sLastRetriedShortId = videoId;
        sLastShortRetryAtMs = now;
        return true;
    }

    /**
     * Allows up to 2 automatic Shorts feed reloads within a 20s window.
     */
    public static synchronized boolean shouldRetryShortsFeed() {
        long now = System.currentTimeMillis();
        if ((now - sLastFeedRetryAtMs) >= RETRY_WINDOW_MS) {
            sFeedRetryCount = 0;
        }
        if (sFeedRetryCount >= MAX_FEED_RETRIES) {
            return false;
        }
        sFeedRetryCount++;
        sLastFeedRetryAtMs = now;
        return true;
    }

    /**
     * Resets the Shorts feed retry counter once items are successfully appended.
     */
    public static synchronized void clearShortsFeedRetry() {
        sFeedRetryCount = 0;
    }

    /**
     * Returns true if the given list is non-null and contains at least one element.
     */
    public static boolean hasNonEmptyItems(java.util.List<?> items) {
        return items != null && !items.isEmpty();
    }

    private static void safeLog(String msg) {
        try {
            android.util.Log.d("TubrShorts", msg);
        } catch (Throwable ignored) {
            // Host JVM tests have no android.util.Log implementation.
        }
    }

    public static void logFeed(String stage, int count, String detail) {
        safeLog("feed " + stage + " count=" + count + (detail != null ? " detail=" + detail : ""));
    }

    public static void logFormatInfo(String videoId, boolean dash, boolean sabr, boolean hls, boolean url) {
        safeLog("format video=" + videoId + " dash=" + dash + " sabr=" + sabr + " hls=" + hls + " url=" + url);
    }

    public static void logFormatInfo(
            String videoId,
            boolean dash,
            boolean sabr,
            boolean hls,
            boolean url,
            boolean unplayable,
            boolean botCheck,
            String reason) {
        safeLog("format video=" + videoId
                + " dash=" + dash
                + " sabr=" + sabr
                + " hls=" + hls
                + " url=" + url
                + " unplayable=" + unplayable
                + " botCheck=" + botCheck
                + (reason != null ? " reason=" + reason : ""));
    }

    public static void logPreloadNext(int currentPos, String reason) {
        safeLog("preload_next pos=" + currentPos + " next=" + (currentPos + 1) + " reason=" + reason);
    }

    public static void logSourceBuilt(String videoId, String kind) {
        safeLog("source video=" + videoId + " kind=" + kind);
    }

    public static void logPlaybackState(String videoId, int state) {
        safeLog("video=" + videoId + " state=" + state);
    }

    public static void logError(String stage, String videoId, Throwable err) {
        String errDesc = err != null ? (err.getClass().getSimpleName() + ":" + err.getMessage()) : "null";
        safeLog("error stage=" + stage + " video=" + videoId + " err=" + errDesc);
    }

    private static final String PREFS_NAME = "newtube_anti_block";
    private static final String KEY_SHORTS_BG_PLAY = "shorts_background_play";

    private static volatile Boolean sBackgroundShortsEnabled = null;
    private static volatile boolean sShortsHostVisible = true;
    private static volatile boolean sScreenOffReceiverRegistered = false;
    private static volatile WeakReference<Object> sShortsControllerRef = null;
    private static volatile WeakReference<Object> sPlaybackActivityRef = null;

    public static boolean isBackgroundShortsEnabled(Context context) {
        Boolean cached = sBackgroundShortsEnabled;
        if (cached != null) {
            return cached;
        }
        if (context == null) {
            return false;
        }
        boolean value = false;
        try {
            SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            value = prefs.getBoolean(KEY_SHORTS_BG_PLAY, false);
        } catch (Throwable ignored) {
        }
        sBackgroundShortsEnabled = value;
        return value;
    }

    public static void setBackgroundShortsEnabled(Context context, boolean enabled) {
        sBackgroundShortsEnabled = enabled;
        if (context == null) {
            return;
        }
        try {
            SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            prefs.edit().putBoolean(KEY_SHORTS_BG_PLAY, enabled).apply();
        } catch (Throwable ignored) {
        }
    }

    public static void setBackgroundShortsForTest(Boolean override) {
        sBackgroundShortsEnabled = override;
    }

    public static void setShortsHostVisible(boolean visible) {
        sShortsHostVisible = visible;
    }

    public static boolean isShortsHostVisible() {
        return sShortsHostVisible;
    }

    public static boolean shouldPauseShortWhenOffScreen(Context context) {
        return !isBackgroundShortsEnabled(context);
    }

    public static boolean shouldPlayShortNow(
            boolean backgroundAllowed,
            boolean hostVisible,
            boolean screenInteractive,
            boolean keyguardLocked) {
        if (backgroundAllowed) {
            return true;
        }
        return hostVisible && screenInteractive && !keyguardLocked;
    }

    public static boolean shouldPlayShortNow(Context context) {
        if (isBackgroundShortsEnabled(context)) {
            return true;
        }
        boolean interactive = true;
        boolean locked = false;
        if (context != null) {
            try {
                PowerManager pm = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
                if (pm != null) {
                    interactive = pm.isInteractive();
                }
            } catch (Throwable ignored) {
            }
            try {
                KeyguardManager km = (KeyguardManager) context.getSystemService(Context.KEYGUARD_SERVICE);
                if (km != null) {
                    locked = km.isKeyguardLocked();
                }
            } catch (Throwable ignored) {
            }
        }
        return shouldPlayShortNow(false, sShortsHostVisible, interactive, locked);
    }

    public static void registerShortsController(Context context, Object controller) {
        if (controller != null) {
            sShortsControllerRef = new WeakReference<>(controller);
        }
        ensureScreenOffReceiver(context);
    }

    public static void registerPlaybackActivity(Context context, Object activity) {
        if (activity != null) {
            sPlaybackActivityRef = new WeakReference<>(activity);
        }
        ensureScreenOffReceiver(context);
    }

    private static void ensureScreenOffReceiver(Context context) {
        if (context == null || sScreenOffReceiverRegistered) {
            return;
        }
        ScreenOffGuard.ensureRegistered(context);
    }

    private static final class ScreenOffGuard {
        static synchronized void ensureRegistered(Context context) {
            if (sScreenOffReceiverRegistered || context == null) {
                return;
            }
            try {
                Context app = context.getApplicationContext();
                if (app == null) {
                    app = context;
                }
                BroadcastReceiver receiver = new BroadcastReceiver() {
                    @Override
                    public void onReceive(Context ctx, Intent intent) {
                        if (intent == null || !Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) {
                            return;
                        }
                        setShortsHostVisible(false);
                        if (isBackgroundShortsEnabled(ctx)) {
                            return;
                        }
                        new Handler(Looper.getMainLooper()).post(() -> {
                            invokeZeroArg(sShortsControllerRef, "pause");
                            invokeZeroArg(sPlaybackActivityRef, "tubrPauseIfShortOffScreen");
                            safeLog("screen_off paused_shorts");
                        });
                    }
                };
                IntentFilter filter = new IntentFilter(Intent.ACTION_SCREEN_OFF);
                if (Build.VERSION.SDK_INT >= 33) {
                    app.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED);
                } else {
                    app.registerReceiver(receiver, filter);
                }
                sScreenOffReceiverRegistered = true;
            } catch (Throwable ignored) {
            }
        }
    }

    private static void invokeZeroArg(WeakReference<Object> ref, String methodName) {
        if (ref == null) {
            return;
        }
        Object target = ref.get();
        if (target == null) {
            return;
        }
        try {
            Method m = target.getClass().getMethod(methodName);
            m.invoke(target);
        } catch (Throwable ignored) {
        }
    }

    public static synchronized void resetRetryStateForTest() {
        sLastRetriedShortId = null;
        sLastShortRetryAtMs = 0L;
        sRetryShortCount = 0;
        sLastFeedRetryAtMs = 0L;
        sFeedRetryCount = 0;
        sBackgroundShortsEnabled = null;
        sShortsHostVisible = true;
    }
}
