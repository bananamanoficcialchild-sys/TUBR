package com.newtube.mobile.ui.common;

import com.liskovsoft.sharedutils.okhttp.AntiBlockHook;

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
     * Uses tighter buffer targets for Shorts players while Anti-block is ON so
     * playback starts faster and the preload player does not hoard 20s of data.
     */
    public static int shortsBufferMs(int stockMs, int antiBlockMs) {
        return AntiBlockHook.isEnabled() ? antiBlockMs : stockMs;
    }

    private static final long RETRY_COOLDOWN_MS = 15_000L;
    private static volatile String sLastRetriedShortId = null;
    private static volatile long sLastShortRetryAtMs = 0L;
    private static volatile long sLastFeedRetryAtMs = 0L;

    /**
     * Allows at most one automatic playback retry per Short within the cooldown window.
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
     * Allows at most one automatic Shorts feed reload within the cooldown window.
     */
    public static synchronized boolean shouldRetryShortsFeed() {
        long now = System.currentTimeMillis();
        if ((now - sLastFeedRetryAtMs) < RETRY_COOLDOWN_MS) {
            return false;
        }
        sLastFeedRetryAtMs = now;
        return true;
    }

    public static synchronized void resetRetryStateForTest() {
        sLastRetriedShortId = null;
        sLastShortRetryAtMs = 0L;
        sLastFeedRetryAtMs = 0L;
    }
}
