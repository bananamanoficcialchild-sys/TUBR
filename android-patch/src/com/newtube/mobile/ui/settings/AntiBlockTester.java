package com.newtube.mobile.ui.settings;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import com.liskovsoft.sharedutils.okhttp.AntiBlockHook;
import com.liskovsoft.sharedutils.okhttp.AntiBlockSocketFactory;
import com.liskovsoft.sharedutils.okhttp.AntiBlockStrategies;
import com.liskovsoft.sharedutils.okhttp.DoHResolver;
import com.liskovsoft.sharedutils.okhttp.NativeCiadpi;
import com.liskovsoft.sharedutils.okhttp.PublicDnsResolver;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * Benchmarks curated 2026 Russian TSPU bypass strategies across real YouTube web, Innertube API,
 * thumbnail CDN, live GGC video node handshake, and a 64 KB POST to googlevideo.com/videoplayback
 * (crossing the 16-20 KB TSPU behavioural freeze wall).
 */
public final class AntiBlockTester {
    static final String PROBE_LATENCY_URL = "https://www.youtube.com/generate_204";
    static final String PROBE_API_URL = "https://youtubei.googleapis.com/generate_204";
    static final String PROBE_MEDIA_URL = "https://i.ytimg.com/vi/aqz-KE-bpKQ/hqdefault.jpg";
    static final String WATCH_DISCOVERY_URL = "https://www.youtube.com/watch?v=jNQXAC9IVRw";
    static final String VIDEO_HOST_FALLBACK = "redirector.googlevideo.com";
    static final int VIDEO_PROBE_POST_BYTES = 65_536;
    private static final int WATCH_MAX_READ_BYTES = 300_000;
    private static final String MOBILE_UA =
            "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36";

    static final long MAX_LATENCY_MS = 8_000;
    static final long MAX_MEDIA_ELAPSED_MS = 10_000;
    static final long MIN_SPEED_KBPS = 15;
    static final long FAST_SPEED_KBPS = 250;
    static final long FAST_LATENCY_MS = 1_500;
    static final long FAST_STARTUP_THRESHOLD_MS = 2_500;

    private static final byte[] VIDEO_PROBE_PAYLOAD = new byte[VIDEO_PROBE_POST_BYTES];
    private static final MediaType OCTET_STREAM = MediaType.parse("application/octet-stream");

    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "anti-block-tester");
        t.setDaemon(true);
        return t;
    });

    private AntiBlockTester() {
    }

    public static final class Result {
        public final boolean ok;
        public final boolean tooSlow;
        public final long latencyMs;
        public final long speedKbps;
        public final String errorDetail;
        public final String engineLabel;
        public final String strategyId;
        public final String strategyName;
        public final int testedCount;

        public Result(boolean ok, boolean tooSlow, long latencyMs, long speedKbps, String errorDetail, String engineLabel) {
            this(ok, tooSlow, latencyMs, speedKbps, errorDetail, engineLabel,
                    AntiBlockStrategies.defaultStrategy().id,
                    AntiBlockStrategies.defaultStrategy().shortName,
                    1);
        }

        public Result(boolean ok, boolean tooSlow, long latencyMs, long speedKbps, String errorDetail,
                      String engineLabel, String strategyId, String strategyName, int testedCount) {
            this.ok = ok;
            this.tooSlow = tooSlow;
            this.latencyMs = latencyMs;
            this.speedKbps = speedKbps;
            this.errorDetail = errorDetail;
            this.engineLabel = engineLabel;
            this.strategyId = strategyId;
            this.strategyName = strategyName;
            this.testedCount = testedCount;
        }
    }

    public interface Callback {
        void onComplete(Result result);
    }

    public interface ProgressCallback {
        void onProgress(int index, int total, String strategyName);
    }

    interface Clock {
        long elapsedMs();
    }

    public interface StrategyProbe {
        Result probe(AntiBlockStrategies.Strategy strategy);
    }

    private static boolean isHostByte(char c) {
        return (c >= 'a' && c <= 'z')
                || (c >= 'A' && c <= 'Z')
                || (c >= '0' && c <= '9')
                || c == '-' || c == '.';
    }

    private static boolean isAlphaNum(char c) {
        return (c >= 'a' && c <= 'z')
                || (c >= 'A' && c <= 'Z')
                || (c >= '0' && c <= '9');
    }

    /**
     * Pure-Java extractor for live GGC hostnames ({@code rrN---sn-*.googlevideo.com}) from a
     * YouTube watch page body (supports both raw {@code https://} and URL-encoded {@code https%3A%2F%2F}).
     */
    public static String extractGoogleVideoHost(String body) {
        if (body == null || body.isEmpty()) {
            return null;
        }
        final String mark = "---sn-";
        final String suffix = ".googlevideo.com";
        int from = 0;
        while (from < body.length()) {
            int at = body.indexOf(mark, from);
            if (at < 0) {
                return null;
            }
            int digitsStart = at;
            while (digitsStart > 0 && body.charAt(digitsStart - 1) >= '0' && body.charAt(digitsStart - 1) <= '9') {
                digitsStart--;
            }
            int end = at + mark.length();
            while (end < body.length() && isHostByte(body.charAt(end))) {
                end++;
            }
            if (digitsStart < at && digitsStart >= 2) {
                char c1 = Character.toLowerCase(body.charAt(digitsStart - 2));
                char c2 = Character.toLowerCase(body.charAt(digitsStart - 1));
                if (c1 == 'r' && c2 == 'r') {
                    String candidate = body.substring(digitsStart - 2, end).toLowerCase();
                    if (candidate.endsWith(suffix)) {
                        return candidate;
                    }
                }
            }
            from = at + mark.length();
        }
        return null;
    }

    /** Pure-Java multi-strategy selection policy (zero Android imports, host unit-testable). */
    public static final class Policy {
        private Policy() {
        }

        public static boolean isFastWinner(Result r) {
            return r != null && r.ok && r.speedKbps >= FAST_SPEED_KBPS && r.latencyMs <= FAST_LATENCY_MS;
        }

        private static boolean isVideoDiagnostic(String err) {
            if (err == null || err.isEmpty()) {
                return false;
            }
            String lower = err.toLowerCase();
            return lower.contains("video cdn") || lower.contains("googlevideo");
        }

        public static boolean isBetter(Result candidate, Result currentBest) {
            if (candidate == null) {
                return false;
            }
            if (currentBest == null) {
                return true;
            }
            if (candidate.ok != currentBest.ok) {
                return candidate.ok;
            }
            if (candidate.ok) {
                boolean candFastStart = candidate.latencyMs <= FAST_STARTUP_THRESHOLD_MS;
                boolean bestFastStart = currentBest.latencyMs <= FAST_STARTUP_THRESHOLD_MS;
                if (candFastStart != bestFastStart) {
                    return candFastStart;
                }
                if (candidate.speedKbps != currentBest.speedKbps) {
                    return candidate.speedKbps > currentBest.speedKbps;
                }
                return candidate.latencyMs < currentBest.latencyMs;
            }
            if (candidate.tooSlow != currentBest.tooSlow) {
                return candidate.tooSlow;
            }
            return candidate.speedKbps > currentBest.speedKbps;
        }

        public static Result runMultiStrategyProbe(
                List<AntiBlockStrategies.Strategy> candidates,
                StrategyProbe probe,
                ProgressCallback progress) {
            return runMultiStrategyProbe(candidates, probe, progress, false);
        }

        public static Result runMultiStrategyProbe(
                List<AntiBlockStrategies.Strategy> candidates,
                StrategyProbe probe,
                ProgressCallback progress,
                boolean scanAll) {
            int total = candidates.size();
            Result best = null;
            int tested = 0;
            String lastError = "No candidates";
            boolean anyTooSlow = false;

            for (int i = 0; i < total; i++) {
                AntiBlockStrategies.Strategy s = candidates.get(i);
                if (progress != null) {
                    progress.onProgress(i + 1, total, s.shortName);
                }
                Result r = probe.probe(s);
                tested++;
                if (r.tooSlow) {
                    anyTooSlow = true;
                }
                if (r.errorDetail != null && !r.errorDetail.isEmpty()) {
                    if (isVideoDiagnostic(r.errorDetail) || !isVideoDiagnostic(lastError)) {
                        lastError = r.errorDetail;
                    }
                }
                if (isBetter(r, best)) {
                    best = r;
                }
                if (!scanAll && isFastWinner(r)) {
                    return new Result(true, false, r.latencyMs, r.speedKbps, null,
                            r.engineLabel, s.id, s.shortName, tested);
                }
            }

            if (best != null && best.ok) {
                return new Result(true, false, best.latencyMs, best.speedKbps, null,
                        best.engineLabel, best.strategyId, best.strategyName, tested);
            }
            return new Result(false, anyTooSlow,
                    best != null ? best.latencyMs : 0L,
                    best != null ? best.speedKbps : 0L,
                    lastError,
                    best != null ? best.engineLabel : "DPI engine",
                    candidates.isEmpty() ? AntiBlockStrategies.defaultStrategy().id : candidates.get(0).id,
                    candidates.isEmpty() ? AntiBlockStrategies.defaultStrategy().shortName : candidates.get(0).shortName,
                    tested);
        }
    }

    public static void testAsync(final Callback callback) {
        testAllStrategiesAsync(NativeCiadpi.getConfiguredStrategyId(), false, null, callback);
    }

    public static void testAllStrategiesAsync(
            final String preferredStrategyId,
            final ProgressCallback progressCallback,
            final Callback callback) {
        testAllStrategiesAsync(preferredStrategyId, false, progressCallback, callback);
    }

    public static void testAllStrategiesAsync(
            final String preferredStrategyId,
            final boolean scanAll,
            final ProgressCallback progressCallback,
            final Callback callback) {
        final Handler main = new Handler(Looper.getMainLooper());
        EXECUTOR.execute(() -> {
            final boolean wasRunning = NativeCiadpi.isRunning();
            final String previousStrategyId = NativeCiadpi.getConfiguredStrategyId();
            final DoHResolver sharedDoh = new DoHResolver(PublicDnsResolver.google());
            final AtomicReference<String> discoveredVideoHost = new AtomicReference<>(null);
            List<AntiBlockStrategies.Strategy> candidates =
                    AntiBlockStrategies.orderedWithPreferredFirst(preferredStrategyId);

            final Result winner = Policy.runMultiStrategyProbe(
                    candidates,
                    s -> probeStrategy(s, sharedDoh, discoveredVideoHost),
                    progressCallback == null ? null : (idx, total, name) ->
                            main.post(() -> progressCallback.onProgress(idx, total, name)),
                    scanAll);

            if (winner.ok) {
                // Ensure the winning strategy is actually running when scanAll tested past the winner.
                NativeCiadpi.setConfiguredStrategy(winner.strategyId);
                if (AntiBlockStrategies.byId(winner.strategyId).useNativeCiadpi) {
                    NativeCiadpi.ensureStartedForConfiguredStrategy();
                } else {
                    NativeCiadpi.stop();
                }
            } else {
                NativeCiadpi.setConfiguredStrategy(previousStrategyId);
                if (!wasRunning && !AntiBlockHook.isEnabled()) {
                    NativeCiadpi.stop();
                } else if (AntiBlockHook.isEnabled() && NativeCiadpi.isNativeConfigured()) {
                    NativeCiadpi.restartForConfiguredStrategy();
                }
            }
            main.post(() -> callback.onComplete(winner));
        });
    }

    public static void testSingleStrategyAsync(
            final String strategyId,
            final ProgressCallback progressCallback,
            final Callback callback) {
        final Handler main = new Handler(Looper.getMainLooper());
        EXECUTOR.execute(() -> {
            final boolean wasRunning = NativeCiadpi.isRunning();
            final String previousStrategyId = NativeCiadpi.getConfiguredStrategyId();
            final AntiBlockStrategies.Strategy target = AntiBlockStrategies.byId(strategyId);
            final DoHResolver sharedDoh = new DoHResolver(PublicDnsResolver.google());
            final AtomicReference<String> discoveredVideoHost = new AtomicReference<>(null);

            if (progressCallback != null) {
                main.post(() -> progressCallback.onProgress(1, 1, target.shortName));
            }
            final Result result = probeStrategy(target, sharedDoh, discoveredVideoHost);
            if (!result.ok) {
                NativeCiadpi.setConfiguredStrategy(previousStrategyId);
                if (!wasRunning && !AntiBlockHook.isEnabled()) {
                    NativeCiadpi.stop();
                } else if (AntiBlockHook.isEnabled() && NativeCiadpi.isNativeConfigured()) {
                    NativeCiadpi.restartForConfiguredStrategy();
                }
            }
            main.post(() -> callback.onComplete(result));
        });
    }

    private static Result probeStrategy(
            AntiBlockStrategies.Strategy strategy,
            DoHResolver sharedDoh,
            AtomicReference<String> discoveredVideoHost) {
        int port = -1;
        String engineLabel;
        if (strategy.useNativeCiadpi) {
            port = NativeCiadpi.restartWithArgs(strategy.getArgs());
            engineLabel = port > 0 ? strategy.shortName : "TLS record split";
        } else {
            NativeCiadpi.stop();
            engineLabel = strategy.shortName;
        }
        OkHttpClient client = createTestClient(port, sharedDoh);
        Result raw = runTestFiveEndpoints(
                client,
                PROBE_LATENCY_URL,
                PROBE_API_URL,
                PROBE_MEDIA_URL,
                WATCH_DISCOVERY_URL,
                discoveredVideoHost,
                strategy.hasAutoGroups(),
                SystemClock::elapsedRealtime,
                engineLabel);
        return new Result(raw.ok, raw.tooSlow, raw.latencyMs, raw.speedKbps,
                raw.errorDetail, raw.engineLabel, strategy.id, strategy.shortName, 1);
    }

    static OkHttpClient createTestClient(int ciadpiPort) {
        return createTestClient(ciadpiPort, new DoHResolver(PublicDnsResolver.google()));
    }

    static OkHttpClient createTestClient(int ciadpiPort, DoHResolver sharedDoh) {
        OkHttpClient.Builder builder = new OkHttpClient.Builder()
                .dns(sharedDoh)
                .connectTimeout(5_000, TimeUnit.MILLISECONDS)
                .readTimeout(6_000, TimeUnit.MILLISECONDS)
                .writeTimeout(6_000, TimeUnit.MILLISECONDS)
                .callTimeout(11_000, TimeUnit.MILLISECONDS);
        builder.socketFactory = new AntiBlockSocketFactory(ciadpiPort);
        return builder.build();
    }

    /** Kept for backward compatibility with existing unit tests. */
    static Result runTest(OkHttpClient client, String latencyUrl, String mediaUrl, Clock clock, String engineLabel) {
        return runTestThreeEndpoints(client, latencyUrl, null, mediaUrl, 1, clock, engineLabel);
    }

    static Result runTestThreeEndpoints(
            OkHttpClient client,
            String webUrl,
            String apiUrl,
            String mediaUrl,
            int webAttempts,
            Clock clock,
            String engineLabel) {
        return runTestFiveEndpoints(client, webUrl, apiUrl, mediaUrl, null, null, webAttempts > 1, clock, engineLabel);
    }

    private static String discoverVideoHost(OkHttpClient client, String watchUrl) {
        if (watchUrl == null || watchUrl.isEmpty()) {
            return VIDEO_HOST_FALLBACK;
        }
        try {
            Request req = new Request.Builder()
                    .url(watchUrl)
                    .addHeader("User-Agent", MOBILE_UA)
                    .get()
                    .build();
            try (Response resp = client.newCall(req).execute()) {
                ResponseBody body = resp.body();
                if (body == null) {
                    return VIDEO_HOST_FALLBACK;
                }
                byte[] chunk = new byte[8192];
                java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                try (InputStream in = body.byteStream()) {
                    int n;
                    while (out.size() < WATCH_MAX_READ_BYTES && (n = in.read(chunk)) != -1) {
                        out.write(chunk, 0, Math.min(n, WATCH_MAX_READ_BYTES - out.size()));
                    }
                }
                String host = extractGoogleVideoHost(new String(out.toByteArray(), StandardCharsets.ISO_8859_1));
                return host != null ? host : VIDEO_HOST_FALLBACK;
            }
        } catch (IOException ignored) {
            return VIDEO_HOST_FALLBACK;
        }
    }

    static Result runTestFiveEndpoints(
            OkHttpClient client,
            String webUrl,
            String apiUrl,
            String mediaUrl,
            String watchDiscoveryUrl,
            AtomicReference<String> discoveredVideoHost,
            boolean hasAutoGroups,
            Clock clock,
            String engineLabel) {
        long latencyMs = 0L;
        String webErr = null;
        boolean webOk = false;
        int webAttempts = hasAutoGroups ? 2 : 1;

        // 1. Web probe (allow 2nd attempt for -A auto-group strategies so ciadpi can rotate groups).
        for (int a = 0; a < webAttempts; a++) {
            long t0 = clock.elapsedMs();
            try {
                Request req = new Request.Builder().url(webUrl).get().build();
                try (Response resp = client.newCall(req).execute()) {
                    latencyMs = Math.max(0, clock.elapsedMs() - t0);
                    int code = resp.code();
                    if (code == 204 || code == 200) {
                        webOk = true;
                        break;
                    }
                    webErr = "Web HTTP " + code;
                }
            } catch (IOException e) {
                latencyMs = Math.max(0, clock.elapsedMs() - t0);
                webErr = "Web " + e.getClass().getSimpleName();
            }
        }
        if (!webOk) {
            return new Result(false, false, latencyMs, 0, webErr != null ? webErr : "Web failed", engineLabel);
        }
        if (latencyMs > MAX_LATENCY_MS) {
            return new Result(false, true, latencyMs, 0, "Latency " + latencyMs + " ms", engineLabel);
        }

        // 2. Innertube API probe (youtubei.googleapis.com) when specified.
        if (apiUrl != null && !apiUrl.isEmpty()) {
            try {
                Request req = new Request.Builder().url(apiUrl).get().build();
                try (Response resp = client.newCall(req).execute()) {
                    int code = resp.code();
                    if (code != 204 && code != 200) {
                        return new Result(false, false, latencyMs, 0, "API HTTP " + code, engineLabel);
                    }
                }
            } catch (IOException e) {
                return new Result(false, false, latencyMs, 0, "API " + e.getClass().getSimpleName(), engineLabel);
            }
        }

        // 3. Thumbnail CDN throughput probe (i.ytimg.com).
        long m0 = clock.elapsedMs();
        long totalBytes = 0;
        long thumbElapsedMs;
        try {
            Request req = new Request.Builder().url(mediaUrl).get().build();
            try (Response resp = client.newCall(req).execute()) {
                if (!resp.isSuccessful()) {
                    return new Result(false, false, latencyMs, 0, "Media HTTP " + resp.code(), engineLabel);
                }
                ResponseBody body = resp.body();
                if (body == null) {
                    return new Result(false, false, latencyMs, 0, "Empty media body", engineLabel);
                }
                byte[] buf = new byte[8192];
                try (InputStream in = body.byteStream()) {
                    int n;
                    while ((n = in.read(buf)) != -1) {
                        totalBytes += n;
                        if (clock.elapsedMs() - m0 > MAX_MEDIA_ELAPSED_MS) {
                            long soFarMs = Math.max(1, clock.elapsedMs() - m0);
                            long kbps = (totalBytes * 1000L) / (soFarMs * 1024L);
                            return new Result(false, true, latencyMs, kbps, "Media timeout", engineLabel);
                        }
                    }
                }
            }
            thumbElapsedMs = Math.max(1, clock.elapsedMs() - m0);
        } catch (IOException e) {
            return new Result(false, false, latencyMs, 0, "Media " + e.getClass().getSimpleName(), engineLabel);
        }

        if (totalBytes <= 0) {
            return new Result(false, false, latencyMs, 0, "Zero bytes", engineLabel);
        }

        long thumbSpeedKbps = (totalBytes * 1000L) / (thumbElapsedMs * 1024L);
        if (thumbElapsedMs > MAX_MEDIA_ELAPSED_MS || thumbSpeedKbps < MIN_SPEED_KBPS) {
            return new Result(false, true, latencyMs, thumbSpeedKbps, "Too slow: " + thumbSpeedKbps + " KB/s", engineLabel);
        }

        // If called from legacy 3-endpoint tests (no video discovery requested), stop here.
        if (discoveredVideoHost == null && (watchDiscoveryUrl == null || watchDiscoveryUrl.isEmpty())) {
            return new Result(true, false, latencyMs, thumbSpeedKbps, null, engineLabel);
        }

        // 4. Dynamic GGC discovery (once per scan) + live googlevideo.com handshake probe.
        String videoHost = discoveredVideoHost != null ? discoveredVideoHost.get() : null;
        if (videoHost == null || videoHost.isEmpty()) {
            videoHost = discoverVideoHost(client, watchDiscoveryUrl);
            if (discoveredVideoHost != null) {
                discoveredVideoHost.compareAndSet(null, videoHost);
                videoHost = discoveredVideoHost.get();
            }
        }

        String ggcErr = null;
        boolean ggcOk = false;
        int ggcAttempts = hasAutoGroups ? 3 : 1;
        String ggcPingUrl = "https://" + videoHost + "/generate_204";
        long ggcStartMs = clock.elapsedMs();
        for (int a = 0; a < ggcAttempts; a++) {
            try {
                Request req = new Request.Builder().url(ggcPingUrl).get().build();
                try (Response resp = client.newCall(req).execute()) {
                    int code = resp.code();
                    if (code >= 200 && code < 500) {
                        ggcOk = true;
                        break;
                    }
                    ggcErr = "Video CDN (" + videoHost + ") HTTP " + code;
                }
            } catch (IOException e) {
                ggcErr = "Video CDN (" + videoHost + ") " + e.getClass().getSimpleName();
            }
        }
        long ggcPingMs = Math.max(0, clock.elapsedMs() - ggcStartMs);
        if (!ggcOk) {
            return new Result(false, false, Math.max(latencyMs, ggcPingMs), 0,
                    ggcErr != null ? ggcErr : "Video CDN (" + videoHost + ") failed", engineLabel);
        }
        if (ggcPingMs > MAX_LATENCY_MS) {
            return new Result(false, true, ggcPingMs, 0,
                    "Video CDN slow handshake: " + ggcPingMs + " ms", engineLabel);
        }
        long effectiveLatencyMs = Math.max(latencyMs, ggcPingMs);

        // 5. 64 KB POST to googlevideo.com/videoplayback (crosses the 16-20 KB TSPU freeze wall).
        String videoPostUrl = "https://" + videoHost + "/videoplayback";
        int postAttempts = hasAutoGroups ? 2 : 1;
        boolean postOk = false;
        String postErr = null;
        long videoElapsedMs = 0L;
        for (int a = 0; a < postAttempts; a++) {
            long v0 = clock.elapsedMs();
            try {
                RequestBody payload = RequestBody.create(VIDEO_PROBE_PAYLOAD, OCTET_STREAM);
                Request req = new Request.Builder().url(videoPostUrl).post(payload).build();
                try (Response resp = client.newCall(req).execute()) {
                    videoElapsedMs = Math.max(1, clock.elapsedMs() - v0);
                    int code = resp.code();
                    if (code >= 200 && code < 500) {
                        postOk = true;
                        break;
                    }
                    postErr = "Video CDN (" + videoHost + ") POST HTTP " + code;
                }
            } catch (IOException e) {
                videoElapsedMs = Math.max(1, clock.elapsedMs() - v0);
                postErr = "Video CDN (" + videoHost + ") " + e.getClass().getSimpleName();
            }
        }
        if (!postOk) {
            return new Result(false, false, effectiveLatencyMs, 0,
                    postErr != null ? postErr : "Video CDN (" + videoHost + ") POST failed", engineLabel);
        }

        long videoSpeedKbps = (VIDEO_PROBE_POST_BYTES * 1000L) / (videoElapsedMs * 1024L);
        if (videoElapsedMs > MAX_MEDIA_ELAPSED_MS || videoSpeedKbps < MIN_SPEED_KBPS) {
            return new Result(false, true, effectiveLatencyMs, videoSpeedKbps,
                    "Video CDN slow: " + videoSpeedKbps + " KB/s", engineLabel);
        }

        long effectiveSpeedKbps = Math.min(thumbSpeedKbps, videoSpeedKbps);
        return new Result(true, false, effectiveLatencyMs, effectiveSpeedKbps, null, engineLabel);
    }
}
