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
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * Benchmarks curated 2026 Russian TSPU bypass strategies across real YouTube web, Innertube API,
 * and thumbnail CDN endpoints, selecting the fastest working strategy for the user's network.
 */
public final class AntiBlockTester {
    static final String PROBE_LATENCY_URL = "https://www.youtube.com/generate_204";
    static final String PROBE_API_URL = "https://youtubei.googleapis.com/generate_204";
    static final String PROBE_MEDIA_URL = "https://i.ytimg.com/vi/aqz-KE-bpKQ/hqdefault.jpg";

    static final long MAX_LATENCY_MS = 8_000;
    static final long MAX_MEDIA_ELAPSED_MS = 10_000;
    static final long MIN_SPEED_KBPS = 15;
    static final long FAST_SPEED_KBPS = 120;
    static final long FAST_LATENCY_MS = 2_500;
    static final int EXTRA_CHECKS_AFTER_PASS = 3;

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

    /** Pure-Java multi-strategy selection policy (zero Android imports, host unit-testable). */
    public static final class Policy {
        private Policy() {
        }

        public static boolean isFastWinner(Result r) {
            return r != null && r.ok && r.speedKbps >= FAST_SPEED_KBPS && r.latencyMs <= FAST_LATENCY_MS;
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
            int total = candidates.size();
            Result best = null;
            int tested = 0;
            int extraAfterPass = 0;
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
                    lastError = r.errorDetail;
                }
                if (isBetter(r, best)) {
                    best = r;
                }
                if (isFastWinner(r)) {
                    return new Result(true, false, r.latencyMs, r.speedKbps, null,
                            r.engineLabel, s.id, s.shortName, tested);
                }
                if (best != null && best.ok) {
                    if (!r.ok || r != best) {
                        extraAfterPass++;
                    }
                    if (extraAfterPass >= EXTRA_CHECKS_AFTER_PASS) {
                        break;
                    }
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
        testAllStrategiesAsync(NativeCiadpi.getConfiguredStrategyId(), null, callback);
    }

    public static void testAllStrategiesAsync(
            final String preferredStrategyId,
            final ProgressCallback progressCallback,
            final Callback callback) {
        final Handler main = new Handler(Looper.getMainLooper());
        EXECUTOR.execute(() -> {
            final boolean wasRunning = NativeCiadpi.isRunning();
            final String previousStrategyId = NativeCiadpi.getConfiguredStrategyId();
            final DoHResolver sharedDoh = new DoHResolver(PublicDnsResolver.google());
            List<AntiBlockStrategies.Strategy> candidates =
                    AntiBlockStrategies.orderedWithPreferredFirst(preferredStrategyId);

            final Result winner = Policy.runMultiStrategyProbe(
                    candidates,
                    s -> probeStrategy(s, sharedDoh),
                    progressCallback == null ? null : (idx, total, name) ->
                            main.post(() -> progressCallback.onProgress(idx, total, name)));

            if (winner.ok) {
                // Leave NativeCiadpi running with the winning strategy (zero restart flicker!).
                NativeCiadpi.setConfiguredStrategy(winner.strategyId);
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

            if (progressCallback != null) {
                main.post(() -> progressCallback.onProgress(1, 1, target.shortName));
            }
            final Result result = probeStrategy(target, sharedDoh);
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

    private static Result probeStrategy(AntiBlockStrategies.Strategy strategy, DoHResolver sharedDoh) {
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
        Result raw = runTestThreeEndpoints(
                client,
                PROBE_LATENCY_URL,
                PROBE_API_URL,
                PROBE_MEDIA_URL,
                strategy.hasAutoGroups() ? 2 : 1,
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
                .connectTimeout(4_500, TimeUnit.MILLISECONDS)
                .readTimeout(5_000, TimeUnit.MILLISECONDS)
                .writeTimeout(5_000, TimeUnit.MILLISECONDS)
                .callTimeout(9_000, TimeUnit.MILLISECONDS);
        builder.socketFactory = new AntiBlockSocketFactory(ciadpiPort);
        return builder.build();
    }

    /** Kept for backward compatibility with existing single-strategy unit tests. */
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
        long latencyMs = 0L;
        String webErr = null;
        boolean webOk = false;
        int attempts = Math.max(1, webAttempts);

        // 1. Web probe (allow 2nd attempt for -A auto-group strategies so ciadpi can rotate groups).
        for (int a = 0; a < attempts; a++) {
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
        long elapsedMs;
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
            elapsedMs = Math.max(1, clock.elapsedMs() - m0);
        } catch (IOException e) {
            return new Result(false, false, latencyMs, 0, "Media " + e.getClass().getSimpleName(), engineLabel);
        }

        if (totalBytes <= 0) {
            return new Result(false, false, latencyMs, 0, "Zero bytes", engineLabel);
        }

        long speedKbps = (totalBytes * 1000L) / (elapsedMs * 1024L);
        if (elapsedMs > MAX_MEDIA_ELAPSED_MS || speedKbps < MIN_SPEED_KBPS) {
            return new Result(false, true, latencyMs, speedKbps, "Too slow: " + speedKbps + " KB/s", engineLabel);
        }

        return new Result(true, false, latencyMs, speedKbps, null, engineLabel);
    }
}
