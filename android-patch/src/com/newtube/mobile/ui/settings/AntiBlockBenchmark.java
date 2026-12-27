package com.newtube.mobile.ui.settings;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.telephony.TelephonyManager;
import android.view.Gravity;
import android.view.Window;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.core.content.FileProvider;

import com.liskovsoft.sharedutils.okhttp.AntiBlockHook;
import com.liskovsoft.sharedutils.okhttp.AntiBlockSocketFactory;
import com.liskovsoft.sharedutils.okhttp.AntiBlockStrategies;
import com.liskovsoft.sharedutils.okhttp.DoHResolver;
import com.liskovsoft.sharedutils.okhttp.NativeCiadpi;
import com.liskovsoft.sharedutils.okhttp.PublicDnsResolver;
import com.newtube.mobile.ui.common.AntiBlockPrefs;
import com.newtube.mobile.ui.common.MobileSnackbar;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * TEMPORARY BENCHMARK MINI-UPDATE (v1.0.12) - DELETE IN CLEANUP RELEASE (v1.0.13).
 *
 * <p>Benchmarks the DoH-only baseline plus all 51 Anti-block strategies on the user's real
 * network, runs repeat consistency passes on passing candidates, stamps VPN/transport metadata,
 * exports a full JSON report to Downloads + app cache, and offers a Share sheet and Apply #1.
 */
public final class AntiBlockBenchmark {
    public static final String ID_DIRECT_DOH_ONLY = "direct_doh_only";
    private static final String NAME_DIRECT_DOH_ONLY = "Direct DoH-only baseline (no DPI bypass)";
    private static final String CATEGORY_BASELINE = "baseline";

    private static final String PROBE_WEB_URL = AntiBlockTester.PROBE_LATENCY_URL;
    private static final String PROBE_API_URL = AntiBlockTester.PROBE_API_URL;
    private static final String PROBE_THUMB_URL = AntiBlockTester.PROBE_MEDIA_URL;
    private static final String WATCH_DISCOVERY_URL = AntiBlockTester.WATCH_DISCOVERY_URL;
    private static final String VIDEO_HOST_FALLBACK = AntiBlockTester.VIDEO_HOST_FALLBACK;
    private static final int WATCH_MAX_READ_BYTES = 300_000;
    private static final int VIDEO_POST_64K_BYTES = 65_536;
    private static final int VIDEO_POST_192K_BYTES = 196_608;
    private static final long MAX_STALL_MS = 10_000L;
    private static final String MOBILE_UA =
            "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36";

    private static final byte[] PAYLOAD_64K = new byte[VIDEO_POST_64K_BYTES];
    private static final byte[] PAYLOAD_192K = new byte[VIDEO_POST_192K_BYTES];
    private static final MediaType OCTET_STREAM = MediaType.parse("application/octet-stream");

    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "anti-block-benchmark");
        t.setDaemon(true);
        return t;
    });

    private AntiBlockBenchmark() {
    }

    /** Pure-Java data classes, scoring, ranking, and JSON serialization (zero Android imports). */
    public static final class Policy {
        private Policy() {
        }

        public static final class PassSample {
            public int passIndex;
            public boolean ok;
            public boolean webOk;
            public int webCode;
            public long webMs;
            public String webErr;
            public boolean apiOk;
            public int apiCode;
            public long apiMs;
            public String apiErr;
            public boolean thumbOk;
            public long thumbMs;
            public long thumbBytes;
            public long thumbKbps;
            public String thumbErr;
            public boolean ggcPingOk;
            public int ggcPingCode;
            public long ggcPingMs;
            public String ggcPingErr;
            public boolean video64kOk;
            public long video64kMs;
            public long video64kKbps;
            public String video64kErr;
            public boolean video192kOk;
            public long video192kMs;
            public long video192kKbps;
            public boolean video192kStalled;
            public String video192kErr;
            public String failStage;
            public String failError;
        }

        public static final class StrategyMeasurement {
            public String id;
            public String name;
            public String category;
            public boolean useNativeCiadpi;
            public String[] args = new String[0];
            public boolean baselineOnly;
            public int passesRun;
            public int passesOk;
            public long medianWebMs;
            public long medianApiMs;
            public long medianThumbKbps;
            public long medianGgcPingMs;
            public long maxGgcPingMs;
            public long medianVideo64kKbps;
            public long minVideo64kKbps;
            public boolean video192kOk;
            public long video192kMs;
            public long video192kKbps;
            public boolean video192kStalled;
            public String failStage;
            public String failError;
            public long score;
            public final List<PassSample> passes = new ArrayList<>();

            public boolean isPassing() {
                return passesOk > 0;
            }
        }

        public static final class ReportMeta {
            public String appVersion = "";
            public int versionCode;
            public String timestampUtc = "";
            public String deviceManufacturer = "";
            public String deviceModel = "";
            public String androidRelease = "";
            public int androidSdk;
            public boolean vpnActive;
            public String networkTransport = "UNKNOWN";
            public String carrierName = "";
            public String simCountryIso = "";
            public String networkCountryIso = "";
            public String discoveredGgcHost = "";
            public boolean cancelled;
            public long totalDurationSec;
            public int totalCandidates;
            public int passedCount;
        }

        public static final class BenchmarkReport {
            public final ReportMeta meta;
            public final List<StrategyMeasurement> results;

            public BenchmarkReport(ReportMeta meta, List<StrategyMeasurement> results) {
                this.meta = meta;
                this.results = results;
            }
        }

        public static long median(long[] values, int count) {
            if (values == null || count <= 0) {
                return 0L;
            }
            long[] copy = Arrays.copyOf(values, count);
            Arrays.sort(copy);
            int mid = count / 2;
            if ((count & 1) == 1) {
                return copy[mid];
            }
            return (copy[mid - 1] + copy[mid]) / 2L;
        }

        public static void aggregate(StrategyMeasurement m) {
            int run = m.passes.size();
            m.passesRun = run;
            int ok = 0;
            long[] webMs = new long[run];
            int webN = 0;
            long[] apiMs = new long[run];
            int apiN = 0;
            long[] thumbKbps = new long[run];
            int thumbN = 0;
            long[] ggcMs = new long[run];
            int ggcN = 0;
            long maxGgc = 0L;
            long[] vid64Kbps = new long[run];
            int vid64N = 0;
            long minVid64 = Long.MAX_VALUE;
            boolean v192Ok = false;
            long v192Ms = 0L;
            long v192Kbps = 0L;
            boolean v192Stalled = false;
            String firstFailStage = null;
            String firstFailErr = null;

            for (PassSample p : m.passes) {
                if (p.ok) {
                    ok++;
                } else if (firstFailStage == null) {
                    firstFailStage = p.failStage;
                    firstFailErr = p.failError;
                }
                if (p.webOk) {
                    webMs[webN++] = p.webMs;
                }
                if (p.apiOk) {
                    apiMs[apiN++] = p.apiMs;
                }
                if (p.thumbOk) {
                    thumbKbps[thumbN++] = p.thumbKbps;
                }
                if (p.ggcPingOk) {
                    ggcMs[ggcN++] = p.ggcPingMs;
                    if (p.ggcPingMs > maxGgc) {
                        maxGgc = p.ggcPingMs;
                    }
                }
                if (p.video64kOk) {
                    vid64Kbps[vid64N++] = p.video64kKbps;
                    if (p.video64kKbps < minVid64) {
                        minVid64 = p.video64kKbps;
                    }
                }
                if (p.passIndex == 1) {
                    v192Ok = p.video192kOk;
                    v192Ms = p.video192kMs;
                    v192Kbps = p.video192kKbps;
                    v192Stalled = p.video192kStalled;
                }
            }

            m.passesOk = ok;
            m.medianWebMs = median(webMs, webN);
            m.medianApiMs = median(apiMs, apiN);
            m.medianThumbKbps = median(thumbKbps, thumbN);
            m.medianGgcPingMs = median(ggcMs, ggcN);
            m.maxGgcPingMs = maxGgc;
            m.medianVideo64kKbps = median(vid64Kbps, vid64N);
            m.minVideo64kKbps = vid64N > 0 ? minVid64 : 0L;
            m.video192kOk = v192Ok;
            m.video192kMs = v192Ms;
            m.video192kKbps = v192Kbps;
            m.video192kStalled = v192Stalled;
            if (ok == 0) {
                m.failStage = firstFailStage;
                m.failError = firstFailErr;
            } else {
                m.failStage = null;
                m.failError = null;
            }
            m.score = computeScore(m);
        }

        public static long computeScore(StrategyMeasurement m) {
            if (m == null || m.passesOk <= 0) {
                return 0L;
            }
            double reliability = (double) m.passesOk / Math.max(1, m.passesRun);
            long startupMs = Math.max(m.medianWebMs, m.medianGgcPingMs);
            double startupScore = Math.max(0.0, 1000.0 - startupMs / 5.0);
            double speedScore = Math.min(1000.0, m.medianVideo64kKbps * 1.5);
            double sustainedBonus = m.video192kOk ? Math.min(300.0, m.video192kKbps * 0.5) : 0.0;
            double jitterPenalty = Math.min(250.0, Math.max(0L, m.maxGgcPingMs - m.medianGgcPingMs) / 10.0);
            return Math.max(1L, Math.round(reliability * (startupScore * 1.2 + speedScore + sustainedBonus - jitterPenalty)));
        }

        public static List<StrategyMeasurement> rankAndSort(List<StrategyMeasurement> list) {
            List<StrategyMeasurement> sorted = new ArrayList<>(list);
            for (StrategyMeasurement m : sorted) {
                if (m.score == 0L && m.passesOk > 0) {
                    m.score = computeScore(m);
                }
            }
            Collections.sort(sorted, (a, b) -> {
                if (a.isPassing() != b.isPassing()) {
                    return a.isPassing() ? -1 : 1;
                }
                if (a.score != b.score) {
                    return Long.compare(b.score, a.score);
                }
                long aStart = Math.max(a.medianWebMs, a.medianGgcPingMs);
                long bStart = Math.max(b.medianWebMs, b.medianGgcPingMs);
                if (a.isPassing() && aStart != bStart) {
                    return Long.compare(aStart, bStart);
                }
                if (a.medianVideo64kKbps != b.medianVideo64kKbps) {
                    return Long.compare(b.medianVideo64kKbps, a.medianVideo64kKbps);
                }
                return String.valueOf(a.id).compareTo(String.valueOf(b.id));
            });
            return sorted;
        }

        public static List<StrategyMeasurement> top5Passing(List<StrategyMeasurement> sorted) {
            List<StrategyMeasurement> out = new ArrayList<>(5);
            for (StrategyMeasurement m : sorted) {
                if (m.isPassing()) {
                    out.add(m);
                    if (out.size() >= 5) {
                        break;
                    }
                }
            }
            return out;
        }

        public static StrategyMeasurement bestNonBaselineWinner(List<StrategyMeasurement> sorted) {
            for (StrategyMeasurement m : sorted) {
                if (m.isPassing() && !m.baselineOnly) {
                    return m;
                }
            }
            return null;
        }

        private static JSONArray stringArray(String[] arr) {
            JSONArray ja = new JSONArray();
            if (arr != null) {
                for (String s : arr) {
                    ja.put(s);
                }
            }
            return ja;
        }

        public static String toJson(BenchmarkReport report) {
            try {
                ReportMeta meta = report.meta;
                List<StrategyMeasurement> sorted = rankAndSort(report.results);
                List<StrategyMeasurement> top = top5Passing(sorted);

                int passedCount = 0;
                for (StrategyMeasurement m : sorted) {
                    if (m.isPassing()) {
                        passedCount++;
                    }
                }
                meta.passedCount = passedCount;

                JSONObject root = new JSONObject();

                JSONObject metaObj = new JSONObject();
                metaObj.put("appVersion", meta.appVersion);
                metaObj.put("versionCode", meta.versionCode);
                metaObj.put("timestampUtc", meta.timestampUtc);
                metaObj.put("deviceManufacturer", meta.deviceManufacturer);
                metaObj.put("deviceModel", meta.deviceModel);
                metaObj.put("androidRelease", meta.androidRelease);
                metaObj.put("androidSdk", meta.androidSdk);
                metaObj.put("vpnActive", meta.vpnActive);
                metaObj.put("networkTransport", meta.networkTransport);
                metaObj.put("carrierName", meta.carrierName);
                metaObj.put("simCountryIso", meta.simCountryIso);
                metaObj.put("networkCountryIso", meta.networkCountryIso);
                metaObj.put("discoveredGgcHost", meta.discoveredGgcHost);
                metaObj.put("cancelled", meta.cancelled);
                metaObj.put("totalDurationSec", meta.totalDurationSec);
                metaObj.put("totalCandidates", meta.totalCandidates);
                metaObj.put("passedCount", passedCount);
                root.put("meta", metaObj);

                JSONArray topArr = new JSONArray();
                for (int i = 0; i < top.size(); i++) {
                    StrategyMeasurement m = top.get(i);
                    JSONObject o = new JSONObject();
                    o.put("rank", i + 1);
                    o.put("id", m.id);
                    o.put("name", m.name);
                    o.put("category", m.category);
                    o.put("args", stringArray(m.args));
                    o.put("score", m.score);
                    o.put("passesOk", m.passesOk);
                    o.put("passesRun", m.passesRun);
                    o.put("medianWebMs", m.medianWebMs);
                    o.put("medianApiMs", m.medianApiMs);
                    o.put("medianThumbKbps", m.medianThumbKbps);
                    o.put("medianGgcPingMs", m.medianGgcPingMs);
                    o.put("maxGgcPingMs", m.maxGgcPingMs);
                    o.put("medianVideo64kKbps", m.medianVideo64kKbps);
                    o.put("video192kOk", m.video192kOk);
                    o.put("video192kKbps", m.video192kKbps);
                    topArr.put(o);
                }
                root.put("top5", topArr);

                JSONArray resArr = new JSONArray();
                for (StrategyMeasurement m : sorted) {
                    JSONObject o = new JSONObject();
                    o.put("id", m.id);
                    o.put("name", m.name);
                    o.put("category", m.category);
                    o.put("useNativeCiadpi", m.useNativeCiadpi);
                    o.put("baselineOnly", m.baselineOnly);
                    o.put("args", stringArray(m.args));
                    o.put("passed", m.isPassing());
                    o.put("score", m.score);
                    o.put("passesRun", m.passesRun);
                    o.put("passesOk", m.passesOk);
                    o.put("medianWebMs", m.medianWebMs);
                    o.put("medianApiMs", m.medianApiMs);
                    o.put("medianThumbKbps", m.medianThumbKbps);
                    o.put("medianGgcPingMs", m.medianGgcPingMs);
                    o.put("maxGgcPingMs", m.maxGgcPingMs);
                    o.put("medianVideo64kKbps", m.medianVideo64kKbps);
                    o.put("minVideo64kKbps", m.minVideo64kKbps);
                    o.put("video192kOk", m.video192kOk);
                    o.put("video192kMs", m.video192kMs);
                    o.put("video192kKbps", m.video192kKbps);
                    o.put("video192kStalled", m.video192kStalled);
                    if (m.failStage != null) {
                        o.put("failStage", m.failStage);
                    }
                    if (m.failError != null) {
                        o.put("failError", m.failError);
                    }
                    JSONArray pArr = new JSONArray();
                    for (PassSample p : m.passes) {
                        JSONObject po = new JSONObject();
                        po.put("passIndex", p.passIndex);
                        po.put("ok", p.ok);
                        po.put("webOk", p.webOk);
                        po.put("webCode", p.webCode);
                        po.put("webMs", p.webMs);
                        if (p.webErr != null) po.put("webErr", p.webErr);
                        po.put("apiOk", p.apiOk);
                        po.put("apiCode", p.apiCode);
                        po.put("apiMs", p.apiMs);
                        if (p.apiErr != null) po.put("apiErr", p.apiErr);
                        po.put("thumbOk", p.thumbOk);
                        po.put("thumbMs", p.thumbMs);
                        po.put("thumbBytes", p.thumbBytes);
                        po.put("thumbKbps", p.thumbKbps);
                        if (p.thumbErr != null) po.put("thumbErr", p.thumbErr);
                        po.put("ggcPingOk", p.ggcPingOk);
                        po.put("ggcPingCode", p.ggcPingCode);
                        po.put("ggcPingMs", p.ggcPingMs);
                        if (p.ggcPingErr != null) po.put("ggcPingErr", p.ggcPingErr);
                        po.put("video64kOk", p.video64kOk);
                        po.put("video64kMs", p.video64kMs);
                        po.put("video64kKbps", p.video64kKbps);
                        if (p.video64kErr != null) po.put("video64kErr", p.video64kErr);
                        po.put("video192kOk", p.video192kOk);
                        po.put("video192kMs", p.video192kMs);
                        po.put("video192kKbps", p.video192kKbps);
                        po.put("video192kStalled", p.video192kStalled);
                        if (p.video192kErr != null) po.put("video192kErr", p.video192kErr);
                        if (p.failStage != null) po.put("failStage", p.failStage);
                        if (p.failError != null) po.put("failError", p.failError);
                        pArr.put(po);
                    }
                    o.put("passes", pArr);
                    resArr.put(o);
                }
                root.put("results", resArr);

                return root.toString(2);
            } catch (JSONException e) {
                return "{\"error\":\"" + e.getMessage() + "\"}";
            }
        }
    }

    private static final class ExportedFile {
        final File cacheFile;
        final String displayPath;

        ExportedFile(File cacheFile, String displayPath) {
            this.cacheFile = cacheFile;
            this.displayPath = displayPath;
        }
    }

    public static boolean isVpnActive(Context context) {
        try {
            ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) {
                return false;
            }
            Network active = cm.getActiveNetwork();
            if (active == null) {
                return false;
            }
            NetworkCapabilities caps = cm.getNetworkCapabilities(active);
            return caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN);
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static String detectNetworkTransport(Context context) {
        try {
            ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) {
                return "UNKNOWN";
            }
            Network active = cm.getActiveNetwork();
            if (active == null) {
                return "NONE";
            }
            NetworkCapabilities caps = cm.getNetworkCapabilities(active);
            if (caps == null) {
                return "UNKNOWN";
            }
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                return "WIFI";
            }
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) {
                return "CELLULAR";
            }
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) {
                return "ETHERNET";
            }
            return "OTHER";
        } catch (Throwable ignored) {
            return "UNKNOWN";
        }
    }

    private static Policy.ReportMeta collectMeta(Context context, int totalCandidates) {
        Policy.ReportMeta meta = new Policy.ReportMeta();
        try {
            PackageInfo pi = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
            meta.appVersion = pi.versionName != null ? pi.versionName : "";
            meta.versionCode = pi.versionCode;
        } catch (Throwable ignored) {
        }
        SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.ROOT);
        sdf.setTimeZone(TimeZone.getTimeZone("UTC"));
        meta.timestampUtc = sdf.format(new Date());
        meta.deviceManufacturer = Build.MANUFACTURER != null ? Build.MANUFACTURER : "";
        meta.deviceModel = Build.MODEL != null ? Build.MODEL : "";
        meta.androidRelease = Build.VERSION.RELEASE != null ? Build.VERSION.RELEASE : "";
        meta.androidSdk = Build.VERSION.SDK_INT;
        meta.vpnActive = isVpnActive(context);
        meta.networkTransport = detectNetworkTransport(context);
        try {
            TelephonyManager tm = (TelephonyManager) context.getSystemService(Context.TELEPHONY_SERVICE);
            if (tm != null) {
                meta.carrierName = tm.getNetworkOperatorName() != null ? tm.getNetworkOperatorName() : "";
                meta.simCountryIso = tm.getSimCountryIso() != null ? tm.getSimCountryIso() : "";
                meta.networkCountryIso = tm.getNetworkCountryIso() != null ? tm.getNetworkCountryIso() : "";
            }
        } catch (Throwable ignored) {
        }
        meta.totalCandidates = totalCandidates;
        return meta;
    }

    private static Context resolveUiContext(Context fallback) {
        if (fallback instanceof Activity) {
            Activity a = (Activity) fallback;
            if (!a.isFinishing() && !a.isDestroyed()) {
                return a;
            }
        }
        return null;
    }

    public static void launchFromSettings(final Context context, final SettingsPageFragment page) {
        Context candidate = (page != null && page.isAdded() && page.getActivity() != null)
                ? page.getActivity()
                : context;
        final Context uiContext = resolveUiContext(candidate);
        if (uiContext == null) {
            return;
        }
        final AntiBlockStrings.Pack s = AntiBlockStrings.get(uiContext);
        if (isVpnActive(uiContext)) {
            new AlertDialog.Builder(uiContext)
                    .setTitle(s.benchmarkVpnTitle)
                    .setMessage(s.benchmarkVpnMessage)
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(s.benchmarkRunAnyway, (d, w) -> startBenchmarkDialog(uiContext, page))
                    .show();
        } else {
            startBenchmarkDialog(uiContext, page);
        }
    }

    private static void startBenchmarkDialog(final Context uiContext, final SettingsPageFragment page) {
        final Activity activity = uiContext instanceof Activity ? (Activity) uiContext : null;
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
            return;
        }
        final AntiBlockStrings.Pack s = AntiBlockStrings.get(uiContext);
        final AtomicBoolean cancelled = new AtomicBoolean(false);
        final Context appCtx = uiContext.getApplicationContext();

        int pad = Math.round(24 * uiContext.getResources().getDisplayMetrics().density);
        LinearLayout content = new LinearLayout(uiContext);
        content.setOrientation(LinearLayout.HORIZONTAL);
        content.setPadding(pad, pad, pad, pad);
        content.setGravity(Gravity.CENTER_VERTICAL);
        content.addView(new ProgressBar(uiContext));

        final TextView statusView = new TextView(uiContext);
        final int totalCandidates = AntiBlockStrategies.all().size() + 1;
        statusView.setText(String.format(Locale.ROOT, s.benchmarkProgressFmt, 0, totalCandidates, 0, "\u2014", "\u2014"));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.0f);
        lp.setMarginStart(Math.round(16 * uiContext.getResources().getDisplayMetrics().density));
        content.addView(statusView, lp);

        final AlertDialog progressDialog = new AlertDialog.Builder(uiContext)
                .setTitle(s.benchmarkRowTitle)
                .setView(content)
                .setCancelable(false)
                .setNegativeButton(android.R.string.cancel, (d, w) -> cancelled.set(true))
                .show();
        Window win = progressDialog.getWindow();
        if (win != null) {
            win.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }

        final Handler main = new Handler(Looper.getMainLooper());
        EXECUTOR.execute(() -> {
            final long startWallMs = SystemClock.elapsedRealtime();
            final boolean wasRunning = NativeCiadpi.isRunning();
            final boolean wasEnabled = AntiBlockHook.isEnabled();
            final String previousStrategyId = NativeCiadpi.getConfiguredStrategyId();

            final List<AntiBlockStrategies.Strategy> strategies = AntiBlockStrategies.all();
            final Policy.ReportMeta meta = collectMeta(appCtx, strategies.size() + 1);
            final DoHResolver sharedDoh = new DoHResolver(PublicDnsResolver.google());
            final AtomicReference<String> discoveredGgc = new AtomicReference<>(null);
            final List<Policy.StrategyMeasurement> results = new ArrayList<>(strategies.size() + 1);

            int passedSoFar = 0;
            String bestLabel = "\u2014";
            long bestScore = -1L;

            // Candidate #0: DoH-only baseline (no ciadpi, no TLS record split).
            if (!cancelled.get()) {
                final int idx = 1;
                final int pNow = passedSoFar;
                final String bNow = bestLabel;
                main.post(() -> statusView.setText(
                        String.format(Locale.ROOT, s.benchmarkProgressFmt, idx, meta.totalCandidates, pNow, NAME_DIRECT_DOH_ONLY, bNow)));
                Policy.StrategyMeasurement base = measureCandidate(
                        ID_DIRECT_DOH_ONLY, NAME_DIRECT_DOH_ONLY, CATEGORY_BASELINE,
                        false, true, new String[0], false,
                        sharedDoh, discoveredGgc, cancelled);
                results.add(base);
                if (base.isPassing()) {
                    passedSoFar++;
                    if (base.score > bestScore) {
                        bestScore = base.score;
                        bestLabel = base.name + " (" + Math.max(base.medianWebMs, base.medianGgcPingMs) + " ms, " + base.medianVideo64kKbps + " KB/s)";
                    }
                }
            }

            // All 51 strategies from AntiBlockStrategies.all().
            for (int i = 0; i < strategies.size(); i++) {
                if (cancelled.get()) {
                    break;
                }
                final AntiBlockStrategies.Strategy st = strategies.get(i);
                final int idx = i + 2;
                final int pNow = passedSoFar;
                final String bNow = bestLabel;
                main.post(() -> statusView.setText(
                        String.format(Locale.ROOT, s.benchmarkProgressFmt, idx, meta.totalCandidates, pNow, st.shortName, bNow)));

                Policy.StrategyMeasurement m = measureCandidate(
                        st.id, st.shortName, st.category,
                        st.useNativeCiadpi, false, st.getExtraArgs(), st.hasAutoGroups(),
                        sharedDoh, discoveredGgc, cancelled);
                results.add(m);
                if (m.isPassing()) {
                    passedSoFar++;
                    if (m.score > bestScore) {
                        bestScore = m.score;
                        bestLabel = m.name + " (" + Math.max(m.medianWebMs, m.medianGgcPingMs) + " ms, " + m.medianVideo64kKbps + " KB/s)";
                    }
                }
            }

            meta.cancelled = cancelled.get();
            meta.totalDurationSec = Math.max(0L, (SystemClock.elapsedRealtime() - startWallMs) / 1000L);
            String ggc = discoveredGgc.get();
            meta.discoveredGgcHost = ggc != null ? ggc : VIDEO_HOST_FALLBACK;

            // Restore previous Anti-block runtime state cleanly.
            NativeCiadpi.setConfiguredStrategy(previousStrategyId);
            if (!wasRunning && !wasEnabled) {
                NativeCiadpi.stop();
            } else if (wasEnabled && NativeCiadpi.isNativeConfigured()) {
                NativeCiadpi.restartForConfiguredStrategy();
            }

            final List<Policy.StrategyMeasurement> sorted = Policy.rankAndSort(results);
            final Policy.BenchmarkReport report = new Policy.BenchmarkReport(meta, sorted);
            final String json = Policy.toJson(report);

            SimpleDateFormat fnFmt = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT);
            String fileName = "tubr_benchmark_" + fnFmt.format(new Date()) + ".json";
            final ExportedFile exported = exportReportFile(appCtx, json, fileName);

            main.post(() -> {
                try {
                    if (progressDialog.isShowing()) {
                        progressDialog.dismiss();
                    }
                } catch (IllegalArgumentException ignored) {
                }
                if (activity.isFinishing() || activity.isDestroyed()) {
                    return;
                }
                showResultsDialog(activity, page, s, report, exported, json);
            });
        });
    }

    private static Policy.StrategyMeasurement measureCandidate(
            String id,
            String name,
            String category,
            boolean useNativeCiadpi,
            boolean baselineOnly,
            String[] extraArgs,
            boolean hasAutoGroups,
            DoHResolver sharedDoh,
            AtomicReference<String> discoveredGgc,
            AtomicBoolean cancelled) {
        Policy.StrategyMeasurement m = new Policy.StrategyMeasurement();
        m.id = id;
        m.name = name;
        m.category = category;
        m.useNativeCiadpi = useNativeCiadpi;
        m.baselineOnly = baselineOnly;
        m.args = extraArgs != null ? Arrays.copyOf(extraArgs, extraArgs.length) : new String[0];

        int port = -1;
        if (baselineOnly) {
            NativeCiadpi.stop();
        } else if (useNativeCiadpi) {
            AntiBlockStrategies.Strategy st = AntiBlockStrategies.byId(id);
            port = NativeCiadpi.restartWithArgs(st.getArgs());
            if (port <= 0) {
                Policy.PassSample fail = new Policy.PassSample();
                fail.passIndex = 1;
                fail.ok = false;
                fail.failStage = "ciadpi_start";
                fail.failError = "ciadpi failed to bind/parse args";
                m.passes.add(fail);
                Policy.aggregate(m);
                return m;
            }
        } else {
            NativeCiadpi.stop();
        }

        // Pass 1: full 7-step measurement (web, api, thumb, GGC discovery, ggcPing, 64KB POST, 192KB POST).
        Policy.PassSample p1 = runSinglePass(1, true, baselineOnly, port, hasAutoGroups, sharedDoh, discoveredGgc);
        m.passes.add(p1);

        // Repeat passes (2 & 3) for consistency on passing candidates.
        if (p1.ok && !cancelled.get()) {
            Policy.PassSample p2 = runSinglePass(2, false, baselineOnly, port, hasAutoGroups, sharedDoh, discoveredGgc);
            m.passes.add(p2);
            if (p2.ok && !cancelled.get()) {
                Policy.PassSample p3 = runSinglePass(3, false, baselineOnly, port, hasAutoGroups, sharedDoh, discoveredGgc);
                m.passes.add(p3);
            }
        }

        Policy.aggregate(m);
        return m;
    }

    private static OkHttpClient buildClient(boolean baselineOnly, int ciadpiPort, DoHResolver sharedDoh,
                                            long readMs, long writeMs, long callMs) {
        OkHttpClient.Builder b = new OkHttpClient.Builder()
                .dns(sharedDoh)
                .connectTimeout(3_000, TimeUnit.MILLISECONDS)
                .readTimeout(readMs, TimeUnit.MILLISECONDS)
                .writeTimeout(writeMs, TimeUnit.MILLISECONDS)
                .callTimeout(callMs, TimeUnit.MILLISECONDS);
        if (!baselineOnly) {
            b.socketFactory = new AntiBlockSocketFactory(ciadpiPort);
        }
        return b.build();
    }

    private static String discoverGgcHost(OkHttpClient client) {
        try {
            Request req = new Request.Builder()
                    .url(WATCH_DISCOVERY_URL)
                    .addHeader("User-Agent", MOBILE_UA)
                    .addHeader("Connection", "close")
                    .get()
                    .build();
            try (Response resp = client.newCall(req).execute()) {
                ResponseBody body = resp.body();
                if (body == null) {
                    return null;
                }
                byte[] chunk = new byte[8192];
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                try (InputStream in = body.byteStream()) {
                    int n;
                    while (out.size() < WATCH_MAX_READ_BYTES && (n = in.read(chunk)) != -1) {
                        out.write(chunk, 0, Math.min(n, WATCH_MAX_READ_BYTES - out.size()));
                    }
                }
                return AntiBlockTester.extractGoogleVideoHost(
                        new String(out.toByteArray(), StandardCharsets.ISO_8859_1));
            }
        } catch (IOException ignored) {
            return null;
        }
    }

    private static Policy.PassSample runSinglePass(
            int passIndex,
            boolean fullPass,
            boolean baselineOnly,
            int ciadpiPort,
            boolean hasAutoGroups,
            DoHResolver sharedDoh,
            AtomicReference<String> discoveredGgc) {
        Policy.PassSample p = new Policy.PassSample();
        p.passIndex = passIndex;
        OkHttpClient client = buildClient(baselineOnly, ciadpiPort, sharedDoh, 4_000, 4_000, 6_500);

        // 1. Web probe
        int webAttempts = hasAutoGroups ? 2 : 1;
        for (int a = 0; a < webAttempts; a++) {
            long t0 = SystemClock.elapsedRealtime();
            try {
                Request req = new Request.Builder()
                        .url(PROBE_WEB_URL)
                        .addHeader("Connection", "close")
                        .get()
                        .build();
                try (Response resp = client.newCall(req).execute()) {
                    p.webMs = Math.max(0L, SystemClock.elapsedRealtime() - t0);
                    p.webCode = resp.code();
                    if (p.webCode == 204 || p.webCode == 200) {
                        p.webOk = true;
                        break;
                    }
                    p.webErr = "HTTP " + p.webCode;
                }
            } catch (IOException e) {
                p.webMs = Math.max(0L, SystemClock.elapsedRealtime() - t0);
                p.webErr = e.getClass().getSimpleName();
            }
        }
        if (!p.webOk) {
            p.failStage = "web";
            p.failError = p.webErr;
            return p;
        }

        // 2. Innertube API probe (pass 1 only)
        if (fullPass) {
            long t0 = SystemClock.elapsedRealtime();
            try {
                Request req = new Request.Builder()
                        .url(PROBE_API_URL)
                        .addHeader("Connection", "close")
                        .get()
                        .build();
                try (Response resp = client.newCall(req).execute()) {
                    p.apiMs = Math.max(0L, SystemClock.elapsedRealtime() - t0);
                    p.apiCode = resp.code();
                    if (p.apiCode == 204 || p.apiCode == 200) {
                        p.apiOk = true;
                    } else {
                        p.apiErr = "HTTP " + p.apiCode;
                    }
                }
            } catch (IOException e) {
                p.apiMs = Math.max(0L, SystemClock.elapsedRealtime() - t0);
                p.apiErr = e.getClass().getSimpleName();
            }
            if (!p.apiOk) {
                p.failStage = "api";
                p.failError = p.apiErr;
                return p;
            }

            // 3. Thumbnail probe (pass 1 only)
            long m0 = SystemClock.elapsedRealtime();
            try {
                Request req = new Request.Builder()
                        .url(PROBE_THUMB_URL)
                        .addHeader("Connection", "close")
                        .get()
                        .build();
                try (Response resp = client.newCall(req).execute()) {
                    if (!resp.isSuccessful()) {
                        p.thumbErr = "HTTP " + resp.code();
                    } else {
                        ResponseBody body = resp.body();
                        if (body == null) {
                            p.thumbErr = "Empty body";
                        } else {
                            byte[] buf = new byte[8192];
                            long total = 0L;
                            try (InputStream in = body.byteStream()) {
                                int n;
                                while ((n = in.read(buf)) != -1) {
                                    total += n;
                                    if (SystemClock.elapsedRealtime() - m0 > MAX_STALL_MS) {
                                        p.thumbErr = "Stall timeout";
                                        break;
                                    }
                                }
                            }
                            p.thumbBytes = total;
                            p.thumbMs = Math.max(1L, SystemClock.elapsedRealtime() - m0);
                            p.thumbKbps = (total * 1000L) / (p.thumbMs * 1024L);
                            if (p.thumbErr == null && total > 0) {
                                p.thumbOk = true;
                            }
                        }
                    }
                }
            } catch (IOException e) {
                p.thumbMs = Math.max(1L, SystemClock.elapsedRealtime() - m0);
                p.thumbErr = e.getClass().getSimpleName();
            }
            if (!p.thumbOk) {
                p.failStage = "thumb";
                p.failError = p.thumbErr;
                return p;
            }
        }

        // 4. Discover live GGC host once across the entire benchmark
        String ggcHost = discoveredGgc.get();
        if (ggcHost == null || ggcHost.isEmpty()) {
            String found = discoverGgcHost(client);
            if (found != null && !found.isEmpty()) {
                discoveredGgc.compareAndSet(null, found);
                ggcHost = discoveredGgc.get();
            } else {
                ggcHost = VIDEO_HOST_FALLBACK;
            }
        }

        // 5. GGC handshake ping
        String ggcPingUrl = "https://" + ggcHost + "/generate_204";
        int ggcAttempts = hasAutoGroups ? 2 : 1;
        for (int a = 0; a < ggcAttempts; a++) {
            long t0 = SystemClock.elapsedRealtime();
            try {
                Request req = new Request.Builder()
                        .url(ggcPingUrl)
                        .addHeader("Connection", "close")
                        .get()
                        .build();
                try (Response resp = client.newCall(req).execute()) {
                    p.ggcPingMs = Math.max(0L, SystemClock.elapsedRealtime() - t0);
                    p.ggcPingCode = resp.code();
                    if (p.ggcPingCode >= 200 && p.ggcPingCode < 500) {
                        p.ggcPingOk = true;
                        break;
                    }
                    p.ggcPingErr = "HTTP " + p.ggcPingCode;
                }
            } catch (IOException e) {
                p.ggcPingMs = Math.max(0L, SystemClock.elapsedRealtime() - t0);
                p.ggcPingErr = e.getClass().getSimpleName();
            }
        }
        if (!p.ggcPingOk) {
            p.failStage = "ggc_ping";
            p.failError = p.ggcPingErr;
            return p;
        }

        // 6. 64 KB POST to googlevideo.com/videoplayback (past 16-20 KB TSPU freeze wall)
        String videoPostUrl = "https://" + ggcHost + "/videoplayback";
        int postAttempts = hasAutoGroups ? 2 : 1;
        for (int a = 0; a < postAttempts; a++) {
            long t0 = SystemClock.elapsedRealtime();
            try {
                RequestBody body = RequestBody.create(PAYLOAD_64K, OCTET_STREAM);
                Request req = new Request.Builder()
                        .url(videoPostUrl)
                        .addHeader("Connection", "close")
                        .post(body)
                        .build();
                try (Response resp = client.newCall(req).execute()) {
                    p.video64kMs = Math.max(1L, SystemClock.elapsedRealtime() - t0);
                    int code = resp.code();
                    if (code >= 200 && code < 500) {
                        p.video64kOk = true;
                        p.video64kKbps = (VIDEO_POST_64K_BYTES * 1000L) / (p.video64kMs * 1024L);
                        break;
                    }
                    p.video64kErr = "HTTP " + code;
                }
            } catch (IOException e) {
                p.video64kMs = Math.max(1L, SystemClock.elapsedRealtime() - t0);
                p.video64kErr = e.getClass().getSimpleName();
            }
        }
        if (!p.video64kOk) {
            p.failStage = "video_64k";
            p.failError = p.video64kErr;
            return p;
        }

        // 7. 192 KB sustained POST (pass 1 only — detects mid-stream throttling/stalling)
        if (fullPass) {
            OkHttpClient sustainedClient = buildClient(baselineOnly, ciadpiPort, sharedDoh, 6_000, 6_000, 10_000);
            long t0 = SystemClock.elapsedRealtime();
            try {
                RequestBody body = RequestBody.create(PAYLOAD_192K, OCTET_STREAM);
                Request req = new Request.Builder()
                        .url(videoPostUrl)
                        .addHeader("Connection", "close")
                        .post(body)
                        .build();
                try (Response resp = sustainedClient.newCall(req).execute()) {
                    p.video192kMs = Math.max(1L, SystemClock.elapsedRealtime() - t0);
                    int code = resp.code();
                    if (code >= 200 && code < 500) {
                        p.video192kOk = true;
                        p.video192kKbps = (VIDEO_POST_192K_BYTES * 1000L) / (p.video192kMs * 1024L);
                        p.video192kStalled = p.video192kMs > 8_000L || p.video192kKbps < 20L;
                    } else {
                        p.video192kErr = "HTTP " + code;
                    }
                }
            } catch (IOException e) {
                p.video192kMs = Math.max(1L, SystemClock.elapsedRealtime() - t0);
                p.video192kStalled = true;
                p.video192kErr = e.getClass().getSimpleName();
            }
        }

        p.ok = true;
        return p;
    }

    private static ExportedFile exportReportFile(Context context, String json, String fileName) {
        byte[] data = json.getBytes(StandardCharsets.UTF_8);
        File cacheFile = new File(context.getCacheDir(), fileName);
        try (FileOutputStream fos = new FileOutputStream(cacheFile)) {
            fos.write(data);
            fos.flush();
        } catch (IOException ignored) {
        }

        String displayPath = cacheFile.getAbsolutePath();
        if (Build.VERSION.SDK_INT >= 29) {
            try {
                ContentResolver cr = context.getContentResolver();
                ContentValues cv = new ContentValues();
                cv.put(MediaStore.MediaColumns.DISPLAY_NAME, fileName);
                cv.put(MediaStore.MediaColumns.MIME_TYPE, "application/json");
                cv.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                Uri uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                if (uri != null) {
                    try (OutputStream os = cr.openOutputStream(uri)) {
                        if (os != null) {
                            os.write(data);
                            os.flush();
                            displayPath = "Downloads/" + fileName;
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
        } else {
            try {
                File dlDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
                if (dlDir != null && (dlDir.exists() || dlDir.mkdirs())) {
                    File outFile = new File(dlDir, fileName);
                    try (FileOutputStream fos = new FileOutputStream(outFile)) {
                        fos.write(data);
                        fos.flush();
                        displayPath = "Downloads/" + fileName;
                    }
                }
            } catch (Throwable ignored) {
            }
        }

        return new ExportedFile(cacheFile, displayPath);
    }

    private static void shareReport(Activity activity, ExportedFile exported, String json) {
        try {
            String authority = activity.getPackageName() + ".update_provider";
            Uri uri = FileProvider.getUriForFile(activity, authority, exported.cacheFile);
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType("application/json");
            send.putExtra(Intent.EXTRA_STREAM, uri);
            send.putExtra(Intent.EXTRA_SUBJECT, exported.cacheFile.getName());
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            activity.startActivity(Intent.createChooser(send, exported.cacheFile.getName()));
        } catch (Throwable ignored) {
            try {
                Intent text = new Intent(Intent.ACTION_SEND);
                text.setType("text/plain");
                text.putExtra(Intent.EXTRA_SUBJECT, exported.cacheFile.getName());
                text.putExtra(Intent.EXTRA_TEXT, json);
                activity.startActivity(Intent.createChooser(text, exported.cacheFile.getName()));
            } catch (Throwable ignored2) {
            }
        }
    }

    private static void showResultsDialog(
            final Activity activity,
            final SettingsPageFragment page,
            final AntiBlockStrings.Pack s,
            final Policy.BenchmarkReport report,
            final ExportedFile exported,
            final String json) {
        Policy.ReportMeta meta = report.meta;
        List<Policy.StrategyMeasurement> top5 = Policy.top5Passing(report.results);
        final Policy.StrategyMeasurement winner = Policy.bestNonBaselineWinner(report.results);

        StringBuilder sb = new StringBuilder();
        sb.append(String.format(Locale.ROOT, s.benchmarkSavedFmt, exported.displayPath)).append("\n\n");
        sb.append(String.format(Locale.ROOT,
                "VPN: %s \u00b7 %s \u00b7 %ds\nPassed: %d/%d%s\n\n",
                meta.vpnActive ? "ON" : "OFF",
                meta.networkTransport,
                meta.totalDurationSec,
                meta.passedCount,
                report.results.size(),
                meta.cancelled ? " (cancelled)" : ""));

        if (top5.isEmpty()) {
            sb.append("No strategy passed on this network.");
        } else {
            sb.append("Top ").append(top5.size()).append(":\n");
            for (int i = 0; i < top5.size(); i++) {
                Policy.StrategyMeasurement m = top5.get(i);
                long startMs = Math.max(m.medianWebMs, m.medianGgcPingMs);
                sb.append(String.format(Locale.ROOT,
                        "%d. %s\n   %d ms \u00b7 %d KB/s \u00b7 %d/%d pass \u00b7 score %d\n",
                        i + 1, m.name, startMs, m.medianVideo64kKbps, m.passesOk, m.passesRun, m.score));
            }
        }

        int pad = Math.round(20 * activity.getResources().getDisplayMetrics().density);
        ScrollView sv = new ScrollView(activity);
        TextView tv = new TextView(activity);
        tv.setText(sb.toString().trim());
        tv.setTextIsSelectable(true);
        tv.setPadding(pad, pad / 2, pad, pad / 2);
        sv.addView(tv);

        AlertDialog.Builder b = new AlertDialog.Builder(activity)
                .setTitle(s.benchmarkDoneTitle)
                .setView(sv)
                .setPositiveButton(s.benchmarkShareFile, (d, w) -> shareReport(activity, exported, json))
                .setNegativeButton(android.R.string.ok, null);
        if (winner != null) {
            b.setNeutralButton(s.benchmarkApplyBest, (d, w) -> {
                AntiBlockPrefs.apply(activity, true, winner.id);
                if (page != null && page.isAdded()) {
                    page.rebuild();
                }
                MobileSnackbar.show(activity,
                        String.format(Locale.ROOT, s.enabledFmt, winner.name,
                                Math.max(winner.medianWebMs, winner.medianGgcPingMs),
                                winner.medianVideo64kKbps),
                        null, null);
            });
        }
        b.show();
    }
}
