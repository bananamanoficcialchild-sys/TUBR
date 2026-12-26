package com.newtube.mobile.ui.settings;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Application;
import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.telephony.TelephonyManager;

import com.newtube.mobile.ui.common.AntiBlockPrefs;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.ref.WeakReference;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.Dns;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * Gently detects when the user's stock YouTube connection is slow or failing on a Russian IP
 * network and offers a one-tap prompt to enable Anti-block (at most once per session, snoozed
 * for 6 hours on "Not now", permanently muted on "Don't ask again").
 */
public final class AntiBlockAutoSuggest {
    static final long SNOOZE_MS = 6L * 60L * 60L * 1000L; // 6 hours
    static final long SETTLE_DELAY_MS = 1_500L;
    static final long SLOW_LATENCY_MS = 2_500L;
    static final long SLOW_SPEED_KBPS = 80L;

    private static final String PROBE_LATENCY_URL = "https://www.youtube.com/generate_204";
    private static final String PROBE_MEDIA_URL = "https://i.ytimg.com/vi/aqz-KE-bpKQ/maxresdefault.jpg";

    private static final String[] GEOIP_ENDPOINTS = {
            "https://api.country.is/",
            "http://ip-api.com/json/?fields=countryCode",
            "https://ipwho.is/?fields=country_code",
    };

    private static final AtomicBoolean sRegistered = new AtomicBoolean(false);
    private static final AtomicBoolean sCheckedThisSession = new AtomicBoolean(false);
    private static volatile WeakReference<Activity> sCurrentActivity = new WeakReference<>(null);

    private AntiBlockAutoSuggest() {
    }

    public static void register(final Application app) {
        if (app == null || !sRegistered.compareAndSet(false, true)) {
            return;
        }
        LifecycleHook.attach(app);
    }

    private static final class LifecycleHook implements Application.ActivityLifecycleCallbacks {
        private final Application mApp;

        private LifecycleHook(Application app) {
            mApp = app;
        }

        static void attach(Application app) {
            app.registerActivityLifecycleCallbacks(new LifecycleHook(app));
        }

        @Override
        public void onActivityResumed(Activity activity) {
            sCurrentActivity = new WeakReference<>(activity);
            maybeScheduleCheck(mApp, activity);
        }

        @Override
        public void onActivityPaused(Activity activity) {
            Activity cur = sCurrentActivity.get();
            if (cur == activity) {
                sCurrentActivity = new WeakReference<>(null);
            }
        }

        @Override public void onActivityCreated(Activity a, Bundle b) {}
        @Override public void onActivityStarted(Activity a) {}
        @Override public void onActivityStopped(Activity a) {}
        @Override public void onActivitySaveInstanceState(Activity a, Bundle outState) {}
        @Override public void onActivityDestroyed(Activity a) {}
    }

    public static final class Policy {
        private Policy() {
        }

        public static boolean isEligibleActivityName(String simpleName) {
            if (simpleName == null) {
                return false;
            }
            return "MobileBrowseActivity".equals(simpleName)
                    || "MobilePlaybackActivity".equals(simpleName)
                    || "MobileSearchActivity".equals(simpleName)
                    || "MobileChannelActivity".equals(simpleName)
                    || "MobileChannelUploadsActivity".equals(simpleName);
        }

        public static boolean isSlowOrFailing(boolean reachable, long latencyMs, long speedKbps) {
            if (!reachable) {
                return true;
            }
            if (latencyMs > SLOW_LATENCY_MS) {
                return true;
            }
            return speedKbps >= 0 && speedKbps < SLOW_SPEED_KBPS;
        }

        public static boolean shouldSuggest(boolean slowOrFailing, String ipCountryCode, String simCountryIso) {
            if (!slowOrFailing) {
                return false;
            }
            if (ipCountryCode != null && !ipCountryCode.trim().isEmpty()) {
                return "RU".equalsIgnoreCase(ipCountryCode.trim());
            }
            return simCountryIso != null && "RU".equalsIgnoreCase(simCountryIso.trim());
        }

        public static String extractCountryCode(String jsonBody) {
            if (jsonBody == null || jsonBody.isEmpty()) {
                return null;
            }
            Matcher m = Pattern.compile(
                    "\"(?:country|countryCode|country_code)\"\\s*:\\s*\"([A-Za-z]{2})\"").matcher(jsonBody);
            if (m.find()) {
                return m.group(1).toUpperCase();
            }
            return null;
        }
    }

    public static boolean isEligibleActivityName(String simpleName) {
        return Policy.isEligibleActivityName(simpleName);
    }

    public static boolean isSlowOrFailing(boolean reachable, long latencyMs, long speedKbps) {
        return Policy.isSlowOrFailing(reachable, latencyMs, speedKbps);
    }

    public static boolean shouldSuggest(boolean slowOrFailing, String ipCountryCode, String simCountryIso) {
        return Policy.shouldSuggest(slowOrFailing, ipCountryCode, simCountryIso);
    }

    public static String extractCountryCode(String jsonBody) {
        return Policy.extractCountryCode(jsonBody);
    }

    private static void maybeScheduleCheck(final Application app, Activity activity) {
        if (activity == null || !isEligibleActivityName(activity.getClass().getSimpleName())) {
            return;
        }
        if (AntiBlockPrefs.isEnabled(app) || AntiBlockPrefs.isSuggestOptedOut(app)) {
            return;
        }
        long lastDismissed = AntiBlockPrefs.getSuggestDismissedMs(app);
        if (lastDismissed > 0L && (System.currentTimeMillis() - lastDismissed) < SNOOZE_MS) {
            return;
        }
        if (!sCheckedThisSession.compareAndSet(false, true)) {
            return;
        }

        Thread t = new Thread(() -> runBackgroundCheck(app), "anti-block-autosuggest");
        t.setDaemon(true);
        t.start();
    }

    private static void runBackgroundCheck(final Application app) {
        try {
            Thread.sleep(SETTLE_DELAY_MS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        }

        if (AntiBlockPrefs.isEnabled(app) || AntiBlockPrefs.isSuggestOptedOut(app)) {
            return;
        }

        // 1. Check stock direct YouTube connectivity (no Anti-block active).
        boolean slowOrFailing = probeStockConnectionSlowOrFailing();
        if (!slowOrFailing) {
            return; // Healthy network — never call GeoIP or bother the user!
        }

        // 2. Only when slow/failing, check whether the device is on a Russian IP (or RU SIM fallback).
        String ipCountry = lookupIpCountryCode();
        String simCountry = readNetworkCountryIso(app);
        if (!shouldSuggest(true, ipCountry, simCountry)) {
            return;
        }

        // 3. Present a gentle one-tap dialog on the resumed content Activity.
        new Handler(Looper.getMainLooper()).post(() -> showSuggestDialog(app));
    }

    private static boolean probeStockConnectionSlowOrFailing() {
        OkHttpClient client = new OkHttpClient.Builder()
                .dns(Dns.SYSTEM)
                .connectTimeout(4, TimeUnit.SECONDS)
                .readTimeout(4, TimeUnit.SECONDS)
                .writeTimeout(4, TimeUnit.SECONDS)
                .callTimeout(6, TimeUnit.SECONDS)
                .build();

        long t0 = SystemClock.elapsedRealtime();
        long latencyMs;
        try {
            Request req = new Request.Builder().url(PROBE_LATENCY_URL).get().build();
            try (Response resp = client.newCall(req).execute()) {
                latencyMs = Math.max(0L, SystemClock.elapsedRealtime() - t0);
                int code = resp.code();
                if (code != 204 && code != 200) {
                    return true;
                }
            }
        } catch (IOException e) {
            return true;
        }

        if (isSlowOrFailing(true, latencyMs, -1L)) {
            return true;
        }

        long m0 = SystemClock.elapsedRealtime();
        long totalBytes = 0L;
        try {
            Request req = new Request.Builder().url(PROBE_MEDIA_URL).get().build();
            try (Response resp = client.newCall(req).execute()) {
                if (!resp.isSuccessful()) {
                    return true;
                }
                ResponseBody body = resp.body();
                if (body == null) {
                    return true;
                }
                byte[] buf = new byte[8192];
                try (InputStream in = body.byteStream()) {
                    int n;
                    while ((n = in.read(buf)) != -1) {
                        totalBytes += n;
                        if (SystemClock.elapsedRealtime() - m0 > 5_000L) {
                            long soFar = Math.max(1L, SystemClock.elapsedRealtime() - m0);
                            long kbps = (totalBytes * 1000L) / (soFar * 1024L);
                            return isSlowOrFailing(true, latencyMs, kbps);
                        }
                    }
                }
            }
            long elapsed = Math.max(1L, SystemClock.elapsedRealtime() - m0);
            if (totalBytes <= 0L) {
                return true;
            }
            long speedKbps = (totalBytes * 1000L) / (elapsed * 1024L);
            return isSlowOrFailing(true, latencyMs, speedKbps);
        } catch (IOException e) {
            return true;
        }
    }

    private static String lookupIpCountryCode() {
        for (String endpoint : GEOIP_ENDPOINTS) {
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(endpoint).openConnection(Proxy.NO_PROXY);
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(3_000);
                conn.setReadTimeout(3_000);
                conn.setUseCaches(false);
                if (conn.getResponseCode() != 200) {
                    continue;
                }
                try (InputStream in = conn.getInputStream();
                     ByteArrayOutputStream buf = new ByteArrayOutputStream()) {
                    byte[] tmp = new byte[512];
                    int total = 0;
                    int n;
                    while ((n = in.read(tmp)) != -1 && total < 4096) {
                        buf.write(tmp, 0, n);
                        total += n;
                    }
                    String code = extractCountryCode(buf.toString(StandardCharsets.UTF_8.name()));
                    if (code != null) {
                        return code;
                    }
                }
            } catch (IOException ignored) {
                // Try next GeoIP endpoint.
            } finally {
                if (conn != null) {
                    conn.disconnect();
                }
            }
        }
        return null;
    }

    private static String readNetworkCountryIso(Context context) {
        try {
            TelephonyManager tm = (TelephonyManager) context.getSystemService(Context.TELEPHONY_SERVICE);
            if (tm != null) {
                String iso = tm.getNetworkCountryIso();
                if (iso != null && !iso.trim().isEmpty()) {
                    return iso.trim().toUpperCase();
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static void showSuggestDialog(final Context app) {
        final Activity act = sCurrentActivity.get();
        if (act == null || act.isFinishing() || act.isDestroyed()) {
            return;
        }
        if (AntiBlockPrefs.isEnabled(act) || AntiBlockPrefs.isSuggestOptedOut(act)) {
            return;
        }
        try {
            new AlertDialog.Builder(act)
                    .setTitle("Slow or blocked connection")
                    .setMessage("Your connection to YouTube is failing or very slow on this Russian network. Turn on Anti-block to bypass throttling without a VPN?")
                    .setPositiveButton("Turn on Anti-block", (d, w) -> AntiBlockSettingsHelper.handleToggle(act, true))
                    .setNeutralButton("Not now", (d, w) -> AntiBlockPrefs.markSuggestDismissed(app, System.currentTimeMillis()))
                    .setNegativeButton("Don't ask again", (d, w) -> AntiBlockPrefs.setSuggestOptedOut(app, true))
                    .show();
        } catch (Throwable ignored) {
        }
    }
}
