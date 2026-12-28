package com.newtube.mobile.ui.settings;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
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
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import javax.net.SocketFactory;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * Developer-only exhaustive non-root anti-DPI benchmark and carrier diagnostic suite.
 * Tests ~80 proven bypass techniques across 10 families (no slowness disqualification: >= 1 KB/s
 * counts as passing), runs 3 consistency passes on up to the top 15 winners, measures DNS matrix
 * (DoH / DoT / TCP:53 / System / IPv6), ICMP AutoTTL hop distance, and Cloudflare WARP/AWG/MASQUE
 * reachability, then exports a detailed JSON statistics file to Downloads for analysis.
 */
public final class AntiBlockBenchmark {
    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "tubr-dev-benchmark");
        t.setDaemon(true);
        return t;
    });

    private static final String URL_WHITELIST = "https://ya.ru/generate_204";
    private static final String URL_WEB_204 = "https://www.youtube.com/generate_204";
    private static final String URL_THUMB = "https://i.ytimg.com/vi/dQw4w9WgXcQ/mqdefault.jpg";
    private static final String URL_GGC_REDIR = "https://redirector.googlevideo.com/generate_204";
    private static final String WATCH_DISCOVERY_URL = "https://m.youtube.com/watch?v=dQw4w9WgXcQ";
    private static final String FALLBACK_GGC_HOST = "rr1---sn-4g5e6nsz.googlevideo.com";
    private static final String MOBILE_UA =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36";

    private static final int WATCH_MAX_READ_BYTES = 262_144;
    private static final byte[] PAYLOAD_64K = new byte[64 * 1024];
    private static final byte[] PAYLOAD_192K = new byte[192 * 1024];
    private static final byte[] PAYLOAD_12K = new byte[12 * 1024];

    private static final int STAGE_TIMEOUT_MS = 12_000;
    private static final int DIAG_TIMEOUT_MS = 5_000;
    private static final int MIN_PASS_KBPS = 1;
    private static final int TOP_RETEST_LIMIT = 15;
    private static final int RETEST_PASSES = 3;

    private AntiBlockBenchmark() {
    }

    /**
     * Pure-Java policy, candidate catalog, AutoTTL estimator, scoring, and JSON serializer.
     * Kept completely free of Android imports so host JVM tests verify the full catalog.
     */
    public static final class Policy {
        public static final String[] BASE_PREFIX = new String[] {
                "ciadpi", "-i", "127.0.0.1", "-N", "-U", "-c", "512", "-u", "1800", "-T", "2.5:65536", "-W", "1.5:1:65536"
        };

        public static final class Candidate {
            public final String id;
            public final String name;
            public final String family;
            public final boolean useNative;
            public final boolean useDoh;
            public final boolean chunk12kFreshTcp;
            public final boolean tls12Only;
            public final boolean http11Only;
            public final String pureJavaMode;
            private final String[] extraArgs;

            Candidate(
                    String id,
                    String name,
                    String family,
                    boolean useNative,
                    boolean useDoh,
                    boolean chunk12kFreshTcp,
                    boolean tls12Only,
                    boolean http11Only,
                    String pureJavaMode,
                    String[] extraArgs) {
                this.id = id;
                this.name = name;
                this.family = family;
                this.useNative = useNative;
                this.useDoh = useDoh;
                this.chunk12kFreshTcp = chunk12kFreshTcp;
                this.tls12Only = tls12Only;
                this.http11Only = http11Only;
                this.pureJavaMode = pureJavaMode;
                this.extraArgs = extraArgs != null ? Arrays.copyOf(extraArgs, extraArgs.length) : new String[0];
            }

            static Candidate ciadpi(String id, String name, String family, String... extraArgs) {
                return new Candidate(id, name, family, true, true, false, false, false, "NONE", extraArgs);
            }

            static Candidate ciadpiChunk(String id, String name, String family, String... extraArgs) {
                return new Candidate(id, name, family, true, true, true, false, false, "NONE", extraArgs);
            }

            static Candidate javaMode(String id, String name, String family, String mode, boolean useDoh,
                                      boolean tls12Only, boolean http11Only, boolean chunk12k) {
                return new Candidate(id, name, family, false, useDoh, chunk12k, tls12Only, http11Only, mode, null);
            }

            public String[] getExtraArgs() {
                return Arrays.copyOf(extraArgs, extraArgs.length);
            }

            public String[] getFullCiadpiArgs() {
                if (!useNative) {
                    return new String[0];
                }
                String[] full = new String[BASE_PREFIX.length + extraArgs.length];
                System.arraycopy(BASE_PREFIX, 0, full, 0, BASE_PREFIX.length);
                System.arraycopy(extraArgs, 0, full, BASE_PREFIX.length, extraArgs.length);
                return full;
            }
        }

        public static final class Measurement {
            public final String id;
            public final String name;
            public final String family;
            public final String cliArgs;
            public int passesRun;
            public int passesOk;
            public long webMs = -1;
            public long ggcPingMs = -1;
            public long thumbKbps = -1;
            public long video64kKbps = -1;
            public long video192kKbps = -1;
            public boolean video192kStalled;
            public String failStage = "";
            public String failError = "";
            public long score;
            public final List<Long> webSamples = new ArrayList<>();
            public final List<Long> ggcSamples = new ArrayList<>();
            public final List<Long> kbps64Samples = new ArrayList<>();
            public final List<Long> kbps192Samples = new ArrayList<>();

            Measurement(Candidate c) {
                this.id = c.id;
                this.name = c.name;
                this.family = c.family;
                this.cliArgs = c.useNative ? joinArgs(c.extraArgs) : ("java:" + c.pureJavaMode
                        + (c.chunk12kFreshTcp ? "+chunk12k" : "")
                        + (c.tls12Only ? "+tls12" : "")
                        + (c.http11Only ? "+http11" : "")
                        + (c.useDoh ? "+doh" : "+sysdns"));
            }

            public boolean isPassing() {
                return passesOk > 0;
            }

            void finalizeStats() {
                if (!webSamples.isEmpty()) webMs = median(webSamples);
                if (!ggcSamples.isEmpty()) ggcPingMs = median(ggcSamples);
                if (!kbps64Samples.isEmpty()) video64kKbps = median(kbps64Samples);
                if (!kbps192Samples.isEmpty()) video192kKbps = median(kbps192Samples);
                if (passesOk <= 0) {
                    score = 0;
                    return;
                }
                long latency = Math.max(50L, Math.max(webMs, ggcPingMs));
                long speed = Math.max(0L, video192kKbps > 0 ? video192kKbps : video64kKbps);
                long passBonus = passesOk * 400L;
                long stallPenalty = video192kStalled ? 250L : 0L;
                long latBonus = Math.max(0L, 1200L - Math.min(1200L, latency / 5L));
                long spdBonus = Math.min(2000L, speed);
                score = Math.max(1L, passBonus + latBonus + spdBonus - stallPenalty);
            }

            JSONObject toJson() throws JSONException {
                JSONObject o = new JSONObject();
                o.put("id", id);
                o.put("name", name);
                o.put("family", family);
                o.put("args", cliArgs);
                o.put("passed", isPassing());
                o.put("passesRun", passesRun);
                o.put("passesOk", passesOk);
                o.put("score", score);
                o.put("webMs", webMs);
                o.put("ggcPingMs", ggcPingMs);
                o.put("thumbKbps", thumbKbps);
                o.put("video64kKbps", video64kKbps);
                o.put("video192kKbps", video192kKbps);
                o.put("video192kStalled", video192kStalled);
                o.put("failStage", failStage);
                o.put("failError", failError);
                return o;
            }
        }

        public static int computeAutoTtl(int inboundTtl) {
            if (inboundTtl < 1 || inboundTtl > 255) {
                return -1;
            }
            int initial;
            if (inboundTtl <= 64) {
                initial = 64;
            } else if (inboundTtl <= 128) {
                initial = 128;
            } else {
                initial = 255;
            }
            int hops = initial - inboundTtl;
            if (hops <= 2) {
                return Math.max(1, hops);
            }
            return Math.max(2, Math.min(15, hops - 1));
        }

        public static int estimateHops(int inboundTtl) {
            if (inboundTtl < 1 || inboundTtl > 255) {
                return -1;
            }
            int initial = inboundTtl <= 64 ? 64 : (inboundTtl <= 128 ? 128 : 255);
            return initial - inboundTtl;
        }

        public static List<Candidate> buildCandidates(int discoveredAutoTtl) {
            int autoTtl = (discoveredAutoTtl >= 1 && discoveredAutoTtl <= 15) ? discoveredAutoTtl : 4;
            String ttlStr = String.valueOf(autoTtl);
            List<Candidate> list = new ArrayList<>(90);

            // F1: Baselines (4)
            list.add(Candidate.javaMode("direct_doh_only", "Baseline: Direct + DoH only", "baseline",
                    "DIRECT_NO_BYPASS", true, false, false, false));
            list.add(Candidate.javaMode("direct_system_dns", "Baseline: Direct + System DNS", "baseline",
                    "DIRECT_NO_BYPASS", false, false, false, false));
            list.add(Candidate.javaMode("direct_tls12_only", "Baseline: Direct + TLS 1.2 + DoH", "baseline",
                    "DIRECT_NO_BYPASS", true, true, false, false));
            list.add(Candidate.javaMode("direct_http11_only", "Baseline: Direct + HTTP/1.1 + DoH", "baseline",
                    "DIRECT_NO_BYPASS", true, false, true, false));

            // F2: Clean Multi-Record TLS Split (OOB-free) (10)
            list.add(Candidate.ciadpi("flowseal_multirec", "Flowseal MultiRec (-r1+s -r1+sm -s0*3)", "multirec",
                    "-r1+s", "-r1+sm", "-s0+s", "-s0+sm", "-s0+se"));
            list.add(Candidate.ciadpi("multirec_dual", "Dual TLSRec (-r1+s -r1+sm)", "multirec",
                    "-r1+s", "-r1+sm"));
            list.add(Candidate.ciadpi("multirec_triple", "Triple TLSRec (-r1+s -r3+s -r6+s)", "multirec",
                    "-r1+s", "-r3+s", "-r6+s"));
            list.add(Candidate.ciadpi("multirec_end", "MultiRec + End (-r1+s -r1+sm -r-5+se)", "multirec",
                    "-r1+s", "-r1+sm", "-r-5+se"));
            list.add(Candidate.ciadpi("split1_tlsrec", "Split 1 + TLSRec (-s1 -r1+s)", "multirec",
                    "-s1", "-r1+s"));
            list.add(Candidate.ciadpi("step_split_wide", "Wide Step Split 5:8:2 + TLSRec", "multirec",
                    "-s5:8:2+sm", "-r1+s"));
            list.add(Candidate.ciadpi("step_split_sm", "Step Split 3:5:2 (SNI mid) + TLSRec", "multirec",
                    "-s3:5:2+sm", "-r1+s"));
            list.add(Candidate.ciadpi("step_split_tight", "Tight Step Split 1:3:2 + TLSRec", "multirec",
                    "-s1:3:2+sm", "-r1+s"));
            list.add(Candidate.ciadpi("step_split_dense", "Dense Step Split 1:8:1 + TLSRec", "multirec",
                    "-s1:8:1+s", "-r1+s"));
            list.add(Candidate.ciadpi("ipv4_only_step_split", "IPv4-Only Wide Step Split (-X)", "multirec",
                    "-X", "-s5:8:2+sm", "-r1+s"));

            // F3: Disorder & Multi-Disorder (10)
            list.add(Candidate.ciadpi("dis1", "Disorder 1 (-d1)", "disorder", "-d1"));
            list.add(Candidate.ciadpi("dis1_tlsrec", "Disorder 1 + TLSRec (-d1 -r1+s)", "disorder", "-d1", "-r1+s"));
            list.add(Candidate.ciadpi("dis_step_tlsrec", "Disorder Step 3:5:3 + TLSRec", "disorder",
                    "-d1", "-d3:5:3+s", "-r1+s"));
            list.add(Candidate.ciadpi("tlsrec_end_disorder", "End-of-SNI TLSRec + Disorder", "disorder",
                    "-r-5+se", "-d1+s"));
            list.add(Candidate.ciadpi("multidis_10", "10-Cut Multi-Disorder Cascade", "disorder",
                    "-d1", "-s1+s", "-d3+s", "-s6+s", "-d9+s", "-s12+s", "-d15+s", "-s20+s", "-d25+s", "-s30+s"));
            list.add(Candidate.ciadpi("multisplit_dis1", "Disorder 1 + 8-Cut Multi-Split", "disorder",
                    "-d1", "-s1+s", "-s3+s", "-s6+s", "-s9+s", "-s12+s", "-s15+s", "-s20+s", "-s30+s"));
            list.add(Candidate.ciadpi("dis5_ttl4", "Disorder SNI mid + TTL 4 (-d5+sm -t4)", "disorder",
                    "-d5+sm", "-t4"));
            list.add(Candidate.ciadpi("dis1_split50", "Disorder 1 + Split 50", "disorder",
                    "-d1+s", "-s50+s"));
            list.add(Candidate.ciadpi("dis_cascade_sni", "SNI Fine Disorder Cascade", "disorder",
                    "-d1", "-d3+s", "-s5+s", "-d6+s", "-s7+s", "-d8+s", "-s10+s"));
            list.add(Candidate.ciadpi("dis_early_mix", "Early Disorder + Split Mix", "disorder",
                    "-d1", "-s4", "-d8", "-s1+s", "-s5+s", "-s10+s", "-s20+s"));

            // F4: OOB & DisOOB (15)
            list.add(Candidate.ciadpi("oob1", "OOB 1 (-o1)", "oob", "-o1"));
            list.add(Candidate.ciadpi("oob1_tlsrec", "OOB 1 + TLSRec (-o1 -r1+s)", "oob", "-o1", "-r1+s"));
            list.add(Candidate.ciadpi("oob1_tlsrec_end", "OOB 1 + End TLSRec (-o1 -r-5+se)", "oob", "-o1", "-r-5+se"));
            list.add(Candidate.ciadpi("oob1_dis3", "OOB 1 + Disorder 3 (-o1+s -d3+s)", "oob", "-o1+s", "-d3+s"));
            list.add(Candidate.ciadpi("disoob1", "DisOOB 1 (-q1)", "oob", "-q1"));
            list.add(Candidate.ciadpi("disoob1_tlsrec", "DisOOB 1 + TLSRec (-q1 -r1+s)", "oob", "-q1", "-r1+s"));
            list.add(Candidate.ciadpi("disoob1_t1_tlsrec", "DisOOB 1 + TTL 1 + TLSRec", "oob", "-q1", "-t1", "-r1+s"));
            list.add(Candidate.ciadpi("disoob1_tlsrec25", "DisOOB 1 + TLSRec 25", "oob", "-q1", "-r25+s"));
            list.add(Candidate.ciadpi("s1_disoob1_tlsrec", "Split 1 + DisOOB 1 + TLSRec", "oob", "-s1", "-q1", "-r1+s"));
            list.add(Candidate.ciadpi("s1_oob2_disoob1", "Split 1 + OOB data 2 + DisOOB 1", "oob", "-s1", "-e", "2", "-q1"));
            list.add(Candidate.ciadpi("oob1_s1_tlsrec_e1", "OOB 1 + Split 1 + TLSRec + e=1", "oob", "-o1", "-s1", "-r1+s", "-e", "1"));
            list.add(Candidate.ciadpi("oob3_dis7", "OOB 3 + Disorder 7", "oob", "-o3", "-d7"));
            list.add(Candidate.ciadpi("buf4500_oob_tlsrec", "Buf 4500 + OOB + End TLSRec + Dis", "oob",
                    "-b", "4500", "-o1", "-r-5+se", "-d1+s"));
            list.add(Candidate.ciadpi("buf2048_oob_tlsrec", "Buf 2048 + OOB 1 + TLSRec", "oob",
                    "-b", "2048", "-o1", "-r1+s"));
            list.add(Candidate.ciadpi("disoob2_cascade", "DisOOB 2 + MultiSplit + ModHTTP", "oob",
                    "-q2", "-s4", "-s3+s", "-r3+s", "-s5+s", "-s6+s", "-s7+s", "-s9+s", "-Mh,d,r"));

            // F5: Low-TTL Fake & Chameleon Decoy SNI (20)
            for (int ttl : new int[] { 2, 3, 4, 5, 6, 7, 8, 10, 12, 15 }) {
                list.add(Candidate.ciadpi("fake_google_t" + ttl,
                        "Fake google.com TTL=" + ttl + " (-Qr -r1+s)",
                        "fake_ttl_sweep",
                        "-f-1", "-t" + ttl, "-n", "www.google.com", "-Qr", "-r1+s"));
            }
            list.add(Candidate.ciadpi("autottl_chameleon",
                    "AutoTTL (" + autoTtl + ") Chameleon google.com",
                    "fake_decoy",
                    "-f-1", "-t" + ttlStr, "-n", "www.google.com", "-Qr", "-r1+s"));
            for (String decoy : new String[] { "ya.ru", "vk.com", "mail.ru", "gosuslugi.ru", "ozon.ru", "max.ru" }) {
                String id = "fake_decoy_" + decoy.replace('.', '_');
                list.add(Candidate.ciadpi(id,
                        "Fake decoy " + decoy + " (TTL=" + autoTtl + ")",
                        "fake_decoy",
                        "-f-1", "-t" + ttlStr, "-n", decoy, "-Qr", "-r1+s"));
            }
            list.add(Candidate.ciadpi("byebyedpi_org_universal", "byebyedpi.org Universal (s1+q1+r1)", "fake_preset",
                    "-n", "www.google.com", "-s1", "-q1", "-r1+s", "-As"));
            list.add(Candidate.ciadpi("ttl_ladder_8_5", "TTL Ladder 8 -> 5 (-f-1)", "fake_preset",
                    "-f-1", "-t8", "-As", "-f-1", "-t5"));
            list.add(Candidate.ciadpi("rostelecom_fake_ya", "Rostelecom (-s1 -d2 -e1 -f1 ya.ru)", "fake_preset",
                    "-s1", "-d2", "-e", "1", "-f1", "-n", "ya.ru", "-At"));
            list.add(Candidate.ciadpi("neg_fake_204_tlsrec", "Neg-Offset Fake (-f-204 TTL=5)", "fake_preset",
                    "-f-204", "-t5", "-n", "www.google.com", "-r1+s"));
            list.add(Candidate.ciadpi("fake_o4_orig_rand", "Fake -O4 orig,rand ya.ru", "fake_preset",
                    "-f-1", "-t" + ttlStr, "-n", "ya.ru", "-O4", "-Q", "orig,rand", "-r1+s"));
            list.add(Candidate.ciadpi("heavy_combo_f300", "Heavy Combo (-f300+s -f-1 -Qr)", "fake_preset",
                    "-r-1+s", "-s3:7:2+sm", "-d16:3:1+sm", "-o20+sm", "-f300+s", "-f-1", "-Qr"));

            // F6: TLS Record Minor Version Spoof (5)
            list.add(Candidate.ciadpi("minor1_split_rec", "TLS Minor 1 + Split + TLSRec", "tls_minor",
                    "-m1", "-s1+s", "-r1+s"));
            list.add(Candidate.ciadpi("minor2_fake_google", "TLS Minor 2 + Fake google.com", "tls_minor",
                    "-m2", "-n", "www.google.com", "-Qr", "-f-1"));
            list.add(Candidate.ciadpi("minor3_s5_s35", "TLS Minor 3 + Split 5 & 35", "tls_minor",
                    "-m3", "-s5+s", "-s35+s"));
            list.add(Candidate.ciadpi("minor2_fake_t7", "TLS Minor 2 + Fake TTL=7", "tls_minor",
                    "-m2", "-f-1+sm", "-t7"));
            list.add(Candidate.ciadpi("minor4_rec_dis", "TLS Minor 4 + TLSRec + Disorder", "tls_minor",
                    "-m4", "-r1+s", "-d1+s"));

            // F7: Pacing / Wait-Send / Small Buffer / TFO / Def-TTL (6)
            list.add(Candidate.ciadpi("wait_z25", "Wait-Send + Delay 25ms + Step Split", "pacing",
                    "-Z", "-z", "25", "-s1+s", "-s3+sm", "-r1+s"));
            list.add(Candidate.ciadpi("wait_z60", "Wait-Send + Delay 60ms + TLSRec", "pacing",
                    "-Z", "-z", "60", "-s1+s", "-r1+s"));
            list.add(Candidate.ciadpi("buf512_split_rec", "Buf 512 + Split 1 + TLSRec", "pacing",
                    "-b", "512", "-s1+s", "-r1+s"));
            list.add(Candidate.ciadpi("buf1024_dis_rec", "Buf 1024 + Disorder 1 + TLSRec", "pacing",
                    "-b", "1024", "-d1", "-r1+s"));
            list.add(Candidate.ciadpi("tfo_multirec", "TCP Fast Open (-F) + MultiRec", "pacing",
                    "-F", "-r1+s", "-s0+sm"));
            list.add(Candidate.ciadpi("defttl128_multirec", "Default TTL 128 (-g 128) + MultiRec", "pacing",
                    "-g", "128", "-r1+s", "-s0+sm"));

            // F8: NEW Native Non-Root Kernel Tricks (7)
            list.add(Candidate.ciadpi("kernel_mss216_multirec", "Kernel MSS=216 + MultiRec", "kernel",
                    "--tubr-mss", "216", "-r1+s", "-s0+sm"));
            list.add(Candidate.ciadpi("kernel_mss128_step", "Kernel MSS=128 + Step Split", "kernel",
                    "--tubr-mss", "128", "-s5:8:2+sm", "-r1+s"));
            list.add(Candidate.ciadpi("kernel_mss88_tlsrec", "Kernel MSS=88 + TLSRec", "kernel",
                    "--tubr-mss", "88", "-r1+s"));
            list.add(Candidate.ciadpi("kernel_wclamp1024_step", "Kernel WCLAMP=1024 + Step Split", "kernel",
                    "--tubr-wclamp", "1024", "-s5:8:2+sm", "-r1+s"));
            list.add(Candidate.ciadpi("kernel_wclamp512_multirec", "Kernel WCLAMP=512 + MultiRec + Dis", "kernel",
                    "--tubr-wclamp", "512", "-r1+s", "-r1+sm", "-d1"));
            list.add(Candidate.ciadpi("velamirel_mts_16kb_pq", "VelaMirel MSS=216 + WCLAMP=1024 PQ", "kernel",
                    "--tubr-mss", "216", "--tubr-wclamp", "1024", "-r1+s", "-r1+sm", "-d1", "-s0+sm",
                    "-At,r,s,c", "-f-1", "-t" + ttlStr, "-n", "www.google.com", "-Qr"));
            list.add(Candidate.ciadpi("kernel_drop_sack_probe", "Kernel Drop-SACK (-Y, SELinux probe)", "kernel",
                    "-Y", "-s1+s", "-r1+s"));

            // F9: Multi-Group Adaptive Failover Chains & Per-Host -H (4)
            list.add(Candidate.ciadpi("auto_chain_v1", "Production Smart Multi-Chain (Auto)", "adaptive",
                    "-o1", "-r1+s", "-At,r,s,c", "-Ls",
                    "-d1", "-s1+s", "-d3+s", "-s6+s", "-d9+s", "-s12+s", "-d15+s", "-s20+s", "-d25+s", "-s30+s",
                    "-At,r,s,c", "-Ls", "-f-1", "-t" + ttlStr, "-n", "ya.ru", "-Qr", "-r1+s",
                    "-At,r,s,c", "-Ls", "-q1+s", "-s1+sm", "-d3+sm", "-r1+s"));
            list.add(Candidate.ciadpi("velamirel_4group_orthogonal", "VelaMirel 4-Group Orthogonal Chain", "adaptive",
                    "-r1+s", "-r1+sm", "-s0+sm", "-At,r,s,c", "-Ls",
                    "-d1", "-s1+s", "-d3+s", "-s6+s", "-At,r,s,c", "-Ls",
                    "-f-1", "-t" + ttlStr, "-n", "www.google.com", "-Qr", "-r1+s", "-At,r,s,c", "-Ls",
                    "-q1", "-r1+s"));
            list.add(Candidate.ciadpi("byebyedpi_v183_adaptive", "ByeByeDPI v1.8.3 Adaptive Chain", "adaptive",
                    "-s1", "-q1", "-r1+s", "-At,r,s,c", "-Ls",
                    "-f-1", "-t" + ttlStr, "-n", "www.google.com", "-Qr", "-At,r,s,c", "-Ls",
                    "-o1", "-r-5+se", "-d1+s"));
            list.add(Candidate.ciadpi("per_host_ggc_split", "Per-Host GGC WCLAMP=1024 + Step Split", "adaptive",
                    "-H", ":googlevideo.com", "--tubr-wclamp", "1024", "-s5:8:2+sm", "-r1+s",
                    "-A", "n", "-r1+s", "-s0+sm"));

            // F10: Pure-Java Independent Socket Modes + Anti-16 KiB Range Chunking (9)
            list.add(Candidate.javaMode("java_tls_rec_2", "Pure Java: 2-Record SNI Split", "pure_java",
                    "TLS_REC_2_SPLIT", true, false, false, false));
            list.add(Candidate.javaMode("java_tls_rec_5_tiny", "Pure Java: 5-Record Tiny TLS Split", "pure_java",
                    "TLS_REC_5_TINY", true, false, false, false));
            list.add(Candidate.javaMode("java_slow_drip_30ms", "Pure Java: Slow-Drip 2B (30ms pacing)", "pure_java",
                    "TLS_SLOW_DRIP_30MS", true, false, false, false));
            list.add(Candidate.javaMode("java_pad1600_before_sni", "Pure Java: RFC 7685 Pad 1600B before SNI", "pure_java",
                    "TLS_PADDING_1600_BEFORE_SNI", true, false, false, false));
            list.add(Candidate.javaMode("java_pad2600_before_sni", "Pure Java: RFC 7685 Pad 2600B before SNI", "pure_java",
                    "TLS_PADDING_2600_BEFORE_SNI", true, false, false, false));
            list.add(Candidate.javaMode("java_minor_0304_split", "Pure Java: TLS Minor 0x0304 + Split", "pure_java",
                    "TLS_MINOR_0304_SPLIT", true, false, false, false));
            list.add(Candidate.javaMode("java_minor_0302_split", "Pure Java: TLS Minor 0x0302 + Split", "pure_java",
                    "TLS_MINOR_0302_SPLIT", true, false, false, false));
            list.add(Candidate.javaMode("chunk12k_fresh_tcp_direct", "Anti-16KB: 12KB Fresh-TCP Chunks (Direct)", "chunk12k",
                    "DIRECT_NO_BYPASS", true, false, false, true));
            list.add(Candidate.ciadpiChunk("chunk12k_fresh_tcp_step_split", "Anti-16KB: 12KB Fresh-TCP + Step Split", "chunk12k",
                    "-s5:8:2+sm", "-r1+s"));

            return list;
        }

        public static List<Measurement> rankPassing(List<Measurement> all) {
            List<Measurement> passing = new ArrayList<>();
            for (Measurement m : all) {
                if (m.isPassing()) {
                    passing.add(m);
                }
            }
            passing.sort(Comparator.<Measurement>comparingLong(m -> m.score).reversed());
            return passing;
        }

        public static String buildReportJson(
                JSONObject meta,
                JSONObject diagnostics,
                List<Measurement> results) throws JSONException {
            JSONObject root = new JSONObject();
            root.put("schemaVersion", 2);
            root.put("meta", meta);
            root.put("diagnostics", diagnostics);

            List<Measurement> ranked = rankPassing(results);
            JSONArray topArr = new JSONArray();
            for (int i = 0; i < Math.min(10, ranked.size()); i++) {
                topArr.put(ranked.get(i).toJson());
            }
            root.put("topWinners", topArr);

            JSONArray allArr = new JSONArray();
            for (Measurement m : results) {
                allArr.put(m.toJson());
            }
            root.put("results", allArr);
            return root.toString(2);
        }

        private static long median(List<Long> vals) {
            List<Long> copy = new ArrayList<>(vals);
            Collections.sort(copy);
            return copy.get(copy.size() / 2);
        }

        private static String joinArgs(String[] args) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < args.length; i++) {
                if (i > 0) sb.append(' ');
                sb.append(args[i]);
            }
            return sb.toString();
        }
    }

    public static void showConfirmAndRun(final Context uiContext, final SettingsPageFragment page) {
        if (!(uiContext instanceof Activity)) {
            return;
        }
        final Activity activity = (Activity) uiContext;
        if (activity.isFinishing() || activity.isDestroyed()) {
            return;
        }
        final AntiBlockStrings.Pack s = AntiBlockStrings.get(activity);
        new AlertDialog.Builder(activity)
                .setTitle(s.benchDialogTitle)
                .setMessage(s.benchConfirmMsg)
                .setPositiveButton(s.benchStart, (d, w) -> runBenchmark(activity, page))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private static void runBenchmark(final Activity activity, final SettingsPageFragment page) {
        final AntiBlockStrings.Pack s = AntiBlockStrings.get(activity);
        final Context app = activity.getApplicationContext();
        final AtomicBoolean cancelled = new AtomicBoolean(false);

        int pad = Math.round(24 * activity.getResources().getDisplayMetrics().density);
        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.HORIZONTAL);
        content.setPadding(pad, pad, pad, pad);
        content.setGravity(Gravity.CENTER_VERTICAL);
        content.addView(new ProgressBar(activity));

        final TextView statusView = new TextView(activity);
        statusView.setText("Running diagnostics (DNS / AutoTTL / WARP)\u2026");
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.0f);
        lp.setMarginStart(Math.round(16 * activity.getResources().getDisplayMetrics().density));
        content.addView(statusView, lp);

        final AlertDialog progress = new AlertDialog.Builder(activity)
                .setTitle(s.benchDialogTitle)
                .setView(content)
                .setCancelable(false)
                .setNegativeButton(android.R.string.cancel, (d, w) -> cancelled.set(true))
                .show();
        Window win = progress.getWindow();
        if (win != null) {
            win.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }

        final Handler main = new Handler(Looper.getMainLooper());
        EXECUTOR.execute(() -> {
            final long startMs = SystemClock.elapsedRealtime();
            final boolean wasEnabled = AntiBlockHook.isEnabled();
            final String prevStrategy = NativeCiadpi.getConfiguredStrategyId();
            final DoHResolver sharedDoh = new DoHResolver(PublicDnsResolver.google());
            final AtomicReference<String> discoveredGgcHost = new AtomicReference<>(null);

            JSONObject diagnostics = new JSONObject();
            int autoTtl = 4;
            List<Policy.Measurement> measurements = new ArrayList<>();

            try {
                // Phase 0: Diagnostics
                NativeCiadpi.stop();
                diagnostics = collectDiagnostics(sharedDoh, discoveredGgcHost);
                autoTtl = diagnostics.optInt("recommendedAutoTtl", 4);

                // Phase 1: Full candidate matrix (pass 1)
                List<Policy.Candidate> candidates = Policy.buildCandidates(autoTtl);
                int passedSoFar = 0;
                for (int i = 0; i < candidates.size() && !cancelled.get(); i++) {
                    Policy.Candidate c = candidates.get(i);
                    final int idx = i + 1;
                    final int total = candidates.size();
                    final int pNow = passedSoFar;
                    main.post(() -> statusView.setText(
                            String.format(Locale.ROOT, s.benchRunningFmt, idx, total, pNow, c.name)));

                    Policy.Measurement m = new Policy.Measurement(c);
                    runSinglePass(c, m, sharedDoh, discoveredGgcHost);
                    if (m.isPassing()) {
                        passedSoFar++;
                    }
                    measurements.add(m);
                }

                // Phase 2: 2 extra consistency passes for top winners (3/3 total)
                List<Policy.Measurement> prelimRanked = Policy.rankPassing(measurements);
                int retestCount = Math.min(TOP_RETEST_LIMIT, prelimRanked.size());
                for (int r = 0; r < retestCount && !cancelled.get(); r++) {
                    Policy.Measurement m = prelimRanked.get(r);
                    Policy.Candidate c = findCandidateById(candidates, m.id);
                    if (c == null) continue;
                    for (int pass = 2; pass <= RETEST_PASSES && !cancelled.get(); pass++) {
                        final String label = "Verify " + pass + "/" + RETEST_PASSES + ": " + c.name;
                        final int cur = r + 1;
                        final int pNow = passedSoFar;
                        main.post(() -> statusView.setText(
                                String.format(Locale.ROOT, s.benchRunningFmt, cur, retestCount, pNow, label)));
                        runSinglePass(c, m, sharedDoh, discoveredGgcHost);
                    }
                }

                for (Policy.Measurement m : measurements) {
                    m.finalizeStats();
                }

                String finalGgcHost = discoveredGgcHost.get() != null ? discoveredGgcHost.get() : FALLBACK_GGC_HOST;
                JSONObject meta = collectMeta(app, measurements, startMs, cancelled.get(), autoTtl, finalGgcHost);
                final String json = Policy.buildReportJson(meta, diagnostics, measurements);
                final ExportedFile exported = exportJson(app, json);

                main.post(() -> {
                    dismissQuietly(progress);
                    if (!activity.isFinishing() && !activity.isDestroyed()) {
                        showResultsDialog(activity, page, s, meta, measurements, exported, json);
                    }
                });
            } catch (Throwable t) {
                final String errMsg = t.getClass().getSimpleName() + ": " + t.getMessage();
                main.post(() -> {
                    dismissQuietly(progress);
                    if (!activity.isFinishing() && !activity.isDestroyed()) {
                        new AlertDialog.Builder(activity)
                                .setTitle(s.benchDialogTitle)
                                .setMessage("Benchmark failed: " + errMsg)
                                .setPositiveButton(android.R.string.ok, null)
                                .show();
                    }
                });
            } finally {
                NativeCiadpi.stop();
                AntiBlockHook.applyState(wasEnabled, prevStrategy);
                if (wasEnabled && NativeCiadpi.isNativeConfigured()) {
                    NativeCiadpi.ensureStartedForConfiguredStrategy();
                }
            }
        });
    }

    private static Policy.Candidate findCandidateById(List<Policy.Candidate> list, String id) {
        for (Policy.Candidate c : list) {
            if (c.id.equals(id)) return c;
        }
        return null;
    }

    private static JSONObject collectMeta(
            Context app,
            List<Policy.Measurement> measurements,
            long startMs,
            boolean cancelled,
            int autoTtl,
            String ggcHost) throws JSONException {
        int passed = 0;
        for (Policy.Measurement m : measurements) {
            if (m.isPassing()) passed++;
        }
        JSONObject meta = new JSONObject();
        meta.put("timestamp", new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", Locale.US).format(new Date()));
        meta.put("totalCandidates", measurements.size());
        meta.put("passedCount", passed);
        meta.put("cancelled", cancelled);
        meta.put("durationSec", (SystemClock.elapsedRealtime() - startMs) / 1000L);
        meta.put("vpnActive", isVpnActive(app));
        meta.put("networkTransport", describeTransport(app));
        meta.put("recommendedAutoTtl", autoTtl);
        meta.put("discoveredGgcHost", ggcHost);
        meta.put("androidSdk", Build.VERSION.SDK_INT);
        meta.put("device", Build.MANUFACTURER + " " + Build.MODEL);
        meta.put("nativeCiadpiAvailable", NativeCiadpi.isAvailable());
        return meta;
    }

    private static JSONObject collectDiagnostics(DoHResolver doh, AtomicReference<String> ggcRef) {
        JSONObject diag = new JSONObject();
        try {
            // 1. Russian whitelist canary vs direct YouTube/GGC
            JSONObject canary = probeDirectStatus(URL_WHITELIST, false, null, DIAG_TIMEOUT_MS);
            JSONObject directYt = probeDirectStatus(URL_WEB_204, false, null, DIAG_TIMEOUT_MS);
            JSONObject directThumb = probeDirectStatus(URL_THUMB, false, null, DIAG_TIMEOUT_MS);
            JSONObject directGgc = probeDirectStatus(URL_GGC_REDIR, false, null, DIAG_TIMEOUT_MS);
            diag.put("whitelistCanary", canary);
            diag.put("directYoutube", directYt);
            diag.put("directThumb", directThumb);
            diag.put("directGgcRedirector", directGgc);

            String loc = directGgc.optString("location", "");
            if (loc.startsWith("https://") && loc.contains(".googlevideo.com")) {
                String host = extractHost(loc, "");
                if (!host.isEmpty() && host.endsWith(".googlevideo.com") && !host.startsWith("redirector.")) {
                    ggcRef.compareAndSet(null, host);
                }
            }

            boolean wlOk = canary.optBoolean("ok", false);
            boolean ytOk = directYt.optBoolean("ok", false);
            String diagnosis = (!wlOk) ? "NO_INTERNET_OR_OUTAGE"
                    : (ytOk ? "YOUTUBE_REACHABLE_DIRECT_OR_VPN" : "TSPU_SNI_OR_IP_BLOCKING");
            diag.put("tspuDiagnosis", diagnosis);

            // 2. DNS Matrix (DoH + DoT + TCP:53 + System + IPv6 AAAA)
            JSONArray dnsArr = new JSONArray();
            String testHost = "www.youtube.com";
            String[][] dohList = new String[][] {
                    { "doh_adguard", "https://94.140.14.14/dns-query" },
                    { "doh_adguard2", "https://94.140.15.15/dns-query" },
                    { "doh_quad9", "https://9.9.9.9/dns-query" },
                    { "doh_google", "https://8.8.8.8/dns-query" },
                    { "doh_mullvad", "https://194.242.2.2/dns-query" },
                    { "doh_cloudflare", "https://1.1.1.1/dns-query" },
                    { "doh_controld", "https://76.76.2.0/dns-query" },
                    { "doh_opendns", "https://208.67.222.222/dns-query" },
                    { "doh_yandex", "https://77.88.8.8/dns-query" },
            };
            for (String[] entry : dohList) {
                dnsArr.put(probeDnsEntry(entry[0], entry[1], "doh", testHost));
            }
            for (String ip : new String[] { "94.140.14.14", "9.9.9.9", "8.8.8.8" }) {
                dnsArr.put(probeDnsEntry("dot_" + ip, ip, "dot", testHost));
                dnsArr.put(probeDnsEntry("tcp53_" + ip, ip, "tcp53", testHost));
            }
            dnsArr.put(probeSystemDns(testHost));
            dnsArr.put(probeDnsEntry("doh_adguard_aaaa", "https://94.140.14.14/dns-query", "doh_aaaa", testHost));
            diag.put("dnsMatrix", dnsArr);

            // 3. ICMP AutoTTL hop measurements
            JSONArray ttlArr = new JSONArray();
            int recommendedAutoTtl = -1;
            String ggcHost = ggcRef.get() != null ? ggcRef.get() : FALLBACK_GGC_HOST;
            for (String h : new String[] { "www.youtube.com", "i.ytimg.com", ggcHost }) {
                JSONObject item = new JSONObject();
                item.put("host", h);
                long t0 = SystemClock.elapsedRealtime();
                try {
                    List<InetAddress> addrs = doh.lookup(h);
                    String ip = firstIpv4(addrs);
                    item.put("ip", ip != null ? ip : "");
                    int inTtl = ip != null ? NativeCiadpi.probeInboundTtl(ip) : -1;
                    int hops = Policy.estimateHops(inTtl);
                    int auto = Policy.computeAutoTtl(inTtl);
                    item.put("inboundTtl", inTtl);
                    item.put("estimatedHops", hops);
                    item.put("autoTtl", auto);
                    if (auto > 0 && recommendedAutoTtl < 0) {
                        recommendedAutoTtl = auto;
                    }
                } catch (Throwable e) {
                    item.put("error", e.getClass().getSimpleName() + ": " + e.getMessage());
                }
                item.put("ms", SystemClock.elapsedRealtime() - t0);
                ttlArr.put(item);
            }
            diag.put("icmpAutoTtl", ttlArr);
            diag.put("recommendedAutoTtl", recommendedAutoTtl > 0 ? recommendedAutoTtl : 4);

            // 4. Free Cloudflare WARP / AWG / MASQUE reachability probes (direct & split)
            JSONArray warpArr = new JSONArray();
            warpArr.put(probeTcpConnect("cf_zt_direct_443", "162.159.137.105", 443, false));
            warpArr.put(probeTcpConnect("warp_reg_direct_443", "162.159.197.3", 443, false));
            warpArr.put(probeTcpConnect("warp_masque_direct_443", "162.159.198.1", 443, false));
            warpArr.put(probeUdpReach("warp_awg_udp_2408", "162.159.192.1", 2408));
            warpArr.put(probeUdpReach("warp_awg_udp_500", "162.159.193.10", 500));
            // Also test TCP 443 through step_split_wide
            int p = NativeCiadpi.restartWithArgs(
                    Policy.Candidate.ciadpi("tmp", "tmp", "tmp", "-s5:8:2+sm", "-r1+s").getFullCiadpiArgs());
            if (p > 0) {
                warpArr.put(probeTcpConnect("cf_zt_split_443", "162.159.137.105", 443, true));
                warpArr.put(probeTcpConnect("warp_reg_split_443", "162.159.197.3", 443, true));
                warpArr.put(probeTcpConnect("warp_masque_split_443", "162.159.198.1", 443, true));
                NativeCiadpi.stop();
            }
            diag.put("warpProbes", warpArr);
        } catch (Throwable ignored) {
        }
        return diag;
    }

    private static JSONObject probeDnsEntry(String name, String target, String kind, String host) throws JSONException {
        JSONObject o = new JSONObject();
        o.put("name", name);
        o.put("kind", kind);
        o.put("target", target);
        long t0 = SystemClock.elapsedRealtime();
        try {
            List<InetAddress> res;
            if ("doh".equals(kind)) {
                res = DoHResolver.probeDohEndpoint(target, host, 1, 2500);
            } else if ("doh_aaaa".equals(kind)) {
                res = DoHResolver.probeDohEndpoint(target, host, 28, 2500);
            } else if ("dot".equals(kind)) {
                res = DoHResolver.probeDotServer(target, host, 1, 2500);
            } else {
                res = DoHResolver.probeTcpDnsServer(target, host, 1, 2500);
            }
            o.put("ok", res != null && !res.isEmpty());
            o.put("count", res != null ? res.size() : 0);
            if (res != null && !res.isEmpty()) {
                o.put("firstIp", res.get(0).getHostAddress());
            }
        } catch (Throwable e) {
            o.put("ok", false);
            o.put("error", e.getClass().getSimpleName() + ": " + e.getMessage());
        }
        o.put("ms", SystemClock.elapsedRealtime() - t0);
        return o;
    }

    private static JSONObject probeSystemDns(String host) throws JSONException {
        JSONObject o = new JSONObject();
        o.put("name", "system_dns");
        o.put("kind", "system");
        long t0 = SystemClock.elapsedRealtime();
        try {
            InetAddress[] addrs = InetAddress.getAllByName(host);
            o.put("ok", addrs.length > 0);
            o.put("count", addrs.length);
            if (addrs.length > 0) o.put("firstIp", addrs[0].getHostAddress());
        } catch (Throwable e) {
            o.put("ok", false);
            o.put("error", e.getClass().getSimpleName() + ": " + e.getMessage());
        }
        o.put("ms", SystemClock.elapsedRealtime() - t0);
        return o;
    }

    private static JSONObject probeTcpConnect(String name, String ip, int port, boolean viaCiadpi) throws JSONException {
        JSONObject o = new JSONObject();
        o.put("name", name);
        o.put("target", ip + ":" + port);
        o.put("viaCiadpi", viaCiadpi);
        long t0 = SystemClock.elapsedRealtime();
        SocketFactory sf = viaCiadpi ? new AntiBlockSocketFactory() : SocketFactory.getDefault();
        try (Socket sock = sf.createSocket()) {
            sock.connect(new InetSocketAddress(ip, port), 3500);
            o.put("ok", true);
        } catch (Throwable e) {
            o.put("ok", false);
            o.put("error", e.getClass().getSimpleName() + ": " + e.getMessage());
        }
        o.put("ms", SystemClock.elapsedRealtime() - t0);
        return o;
    }

    private static JSONObject probeUdpReach(String name, String ip, int port) throws JSONException {
        JSONObject o = new JSONObject();
        o.put("name", name);
        o.put("target", ip + ":" + port);
        long t0 = SystemClock.elapsedRealtime();
        try (DatagramSocket ds = new DatagramSocket()) {
            ds.setSoTimeout(2000);
            // Send a tiny 20-byte RFC 5389 STUN Binding Request probe.
            byte[] stun = new byte[] {
                    0x00, 0x01, 0x00, 0x00,
                    0x21, 0x12, (byte) 0xA4, 0x42,
                    0x11, 0x22, 0x33, 0x44, 0x55, 0x66, 0x77, (byte) 0x88,
                    0x01, 0x02, 0x03, 0x04
            };
            ds.send(new DatagramPacket(stun, stun.length, InetAddress.getByName(ip), port));
            byte[] buf = new byte[128];
            DatagramPacket rp = new DatagramPacket(buf, buf.length);
            ds.receive(rp);
            o.put("ok", true);
            o.put("replyBytes", rp.getLength());
        } catch (Throwable e) {
            o.put("ok", false);
            o.put("error", e.getClass().getSimpleName() + ": " + e.getMessage());
        }
        o.put("ms", SystemClock.elapsedRealtime() - t0);
        return o;
    }

    private static JSONObject probeDirectStatus(String urlStr, boolean follow, SSLSocketFactory sf, int timeoutMs) throws JSONException {
        JSONObject o = new JSONObject();
        o.put("url", urlStr);
        long t0 = SystemClock.elapsedRealtime();
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(urlStr).openConnection(Proxy.NO_PROXY);
            conn.setInstanceFollowRedirects(follow);
            conn.setConnectTimeout(timeoutMs);
            conn.setReadTimeout(timeoutMs);
            conn.setUseCaches(false);
            if (conn instanceof HttpsURLConnection && sf != null) {
                ((HttpsURLConnection) conn).setSSLSocketFactory(sf);
            }
            int code = conn.getResponseCode();
            o.put("code", code);
            o.put("ok", code >= 200 && code < 400);
            String loc = conn.getHeaderField("Location");
            if (loc != null) o.put("location", loc);
        } catch (Throwable e) {
            o.put("ok", false);
            o.put("error", e.getClass().getSimpleName() + ": " + e.getMessage());
        } finally {
            if (conn != null) conn.disconnect();
        }
        o.put("ms", SystemClock.elapsedRealtime() - t0);
        return o;
    }

    private static void runSinglePass(
            Policy.Candidate c,
            Policy.Measurement m,
            DoHResolver doh,
            AtomicReference<String> discoveredGgcHost) {
        m.passesRun++;
        int ciadpiPort = -1;
        if (c.useNative) {
            ciadpiPort = NativeCiadpi.restartWithArgs(c.getFullCiadpiArgs());
            if (ciadpiPort <= 0) {
                if (m.failStage.isEmpty()) {
                    m.failStage = "ciadpi_start";
                    m.failError = "nativeCreateSocket returned " + ciadpiPort;
                }
                return;
            }
        } else {
            NativeCiadpi.stop();
        }

        try {
            SocketFactory tcpFactory;
            if (c.useNative) {
                tcpFactory = new AntiBlockSocketFactory(ciadpiPort);
            } else {
                AntiBlockSocketFactory.PureJavaMode mode;
                try {
                    mode = AntiBlockSocketFactory.PureJavaMode.valueOf(c.pureJavaMode);
                } catch (Throwable ignored) {
                    mode = AntiBlockSocketFactory.PureJavaMode.DIRECT_NO_BYPASS;
                }
                tcpFactory = AntiBlockSocketFactory.forPureJavaMode(mode);
            }
            DoHResolver activeDoh = c.useDoh ? doh : null;

            // Stage 1: youtube.com/generate_204
            long t0 = SystemClock.elapsedRealtime();
            int webCode = fetchStatus(URL_WEB_204, tcpFactory, activeDoh, c.tls12Only, c.http11Only, STAGE_TIMEOUT_MS);
            long webMs = SystemClock.elapsedRealtime() - t0;
            if (webCode < 200 || webCode >= 400) {
                recordFail(m, "web_204", "HTTP " + webCode);
                return;
            }

            // Stage 2: thumbnail i.ytimg.com
            long thumbKbps = fetchGetBytesKbps(URL_THUMB, tcpFactory, activeDoh, c.tls12Only, c.http11Only, STAGE_TIMEOUT_MS);
            if (thumbKbps < MIN_PASS_KBPS) {
                recordFail(m, "thumbnail", "kbps=" + thumbKbps);
                return;
            }
            m.thumbKbps = thumbKbps;

            // Discover user's real local Russian GGC host once per benchmark run using active bypass.
            String ggcHost = discoveredGgcHost.get();
            if (ggcHost == null || ggcHost.isEmpty()) {
                String found = discoverGgcHost(tcpFactory, activeDoh, c.tls12Only, c.http11Only);
                if (found != null && !found.isEmpty()) {
                    discoveredGgcHost.compareAndSet(null, found);
                    ggcHost = discoveredGgcHost.get();
                } else {
                    ggcHost = FALLBACK_GGC_HOST;
                }
            }

            // Stage 3: live GGC ping (GET https://<ggcHost>/generate_204)
            String ggcPingUrl = "https://" + ggcHost + "/generate_204";
            long g0 = SystemClock.elapsedRealtime();
            int ggcCode = fetchStatus(ggcPingUrl, tcpFactory, activeDoh, c.tls12Only, c.http11Only, STAGE_TIMEOUT_MS);
            long ggcMs = SystemClock.elapsedRealtime() - g0;
            if (ggcCode < 200 || ggcCode >= 500) {
                recordFail(m, "ggc_ping", "HTTP " + ggcCode + " (" + ggcHost + ")");
                return;
            }

            // Stage 4: Real 64 KiB POST to https://<ggcHost>/videoplayback (crosses 16-20 KiB TSPU wall).
            String ggcPostUrl = "https://" + ggcHost + "/videoplayback";
            long kbps64 = c.chunk12kFreshTcp
                    ? postChunked12kKbps(ggcPostUrl, 6, tcpFactory, activeDoh, c.tls12Only, STAGE_TIMEOUT_MS)
                    : postPayloadKbps(ggcPostUrl, PAYLOAD_64K, tcpFactory, activeDoh, c.tls12Only, c.http11Only, STAGE_TIMEOUT_MS);
            if (kbps64 < MIN_PASS_KBPS) {
                recordFail(m, "video_64k", "kbps=" + kbps64 + " (" + ggcHost + ")");
                return;
            }

            // Stage 5: Real 192 KiB POST to https://<ggcHost>/videoplayback (detects 16 KiB stall/shaping).
            long kbps192;
            boolean stalled = false;
            try {
                kbps192 = c.chunk12kFreshTcp
                        ? postChunked12kKbps(ggcPostUrl, 16, tcpFactory, activeDoh, c.tls12Only, STAGE_TIMEOUT_MS)
                        : postPayloadKbps(ggcPostUrl, PAYLOAD_192K, tcpFactory, activeDoh, c.tls12Only, c.http11Only, STAGE_TIMEOUT_MS);
                if (kbps192 < MIN_PASS_KBPS) {
                    stalled = true;
                }
            } catch (Throwable ignored) {
                kbps192 = 0;
                stalled = true;
            }

            m.passesOk++;
            m.webSamples.add(webMs);
            m.ggcSamples.add(ggcMs);
            m.kbps64Samples.add(kbps64);
            if (kbps192 > 0) m.kbps192Samples.add(kbps192);
            if (stalled) m.video192kStalled = true;
        } catch (Throwable t) {
            recordFail(m, "exception", t.getClass().getSimpleName() + ": " + t.getMessage());
        } finally {
            if (c.useNative) {
                NativeCiadpi.stop();
            }
        }
    }

    private static final class SimpleHttpResponse {
        final int code;
        final byte[] body;

        SimpleHttpResponse(int code, byte[] body) {
            this.code = code;
            this.body = body;
        }
    }

    private static String discoverGgcHost(
            SocketFactory tcpFactory, DoHResolver doh, boolean tls12Only, boolean http11) {
        try {
            SimpleHttpResponse r = executeHttp11(
                    "GET", WATCH_DISCOVERY_URL, null, tcpFactory, doh, tls12Only,
                    MOBILE_UA, WATCH_MAX_READ_BYTES, STAGE_TIMEOUT_MS);
            if (r.code < 200 || r.code >= 400 || r.body.length == 0) {
                return null;
            }
            return AntiBlockTester.extractGoogleVideoHost(
                    new String(r.body, StandardCharsets.ISO_8859_1));
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void recordFail(Policy.Measurement m, String stage, String err) {
        if (m.failStage.isEmpty()) {
            m.failStage = stage;
            m.failError = err != null ? err : "";
        }
    }

    private static int fetchStatus(
            String urlStr, SocketFactory tcpFactory, DoHResolver doh, boolean tls12Only, boolean http11, int timeoutMs)
            throws IOException {
        return executeHttp11("GET", urlStr, null, tcpFactory, doh, tls12Only, null, 0, timeoutMs).code;
    }

    private static long fetchGetBytesKbps(
            String urlStr, SocketFactory tcpFactory, DoHResolver doh, boolean tls12Only, boolean http11, int timeoutMs)
            throws IOException {
        long t0 = SystemClock.elapsedRealtime();
        SimpleHttpResponse r = executeHttp11("GET", urlStr, null, tcpFactory, doh, tls12Only, null, 256 * 1024, timeoutMs);
        if (r.code < 200 || r.code >= 400) {
            throw new IOException("HTTP " + r.code);
        }
        if (r.body.length <= 0) {
            return 0;
        }
        long elapsed = Math.max(1L, SystemClock.elapsedRealtime() - t0);
        return (r.body.length * 1000L) / (elapsed * 1024L);
    }

    private static long postPayloadKbps(
            String urlStr, byte[] payload, SocketFactory tcpFactory, DoHResolver doh,
            boolean tls12Only, boolean http11, int timeoutMs) throws IOException {
        long t0 = SystemClock.elapsedRealtime();
        SimpleHttpResponse r = executeHttp11("POST", urlStr, payload, tcpFactory, doh, tls12Only, null, 0, timeoutMs);
        if (r.code < 200 || r.code >= 500) {
            throw new IOException("POST HTTP " + r.code);
        }
        long elapsed = Math.max(1L, SystemClock.elapsedRealtime() - t0);
        return (payload.length * 1000L) / (elapsed * 1024L);
    }

    private static long postChunked12kKbps(
            String urlStr, int chunkCount, SocketFactory tcpFactory, DoHResolver doh,
            boolean tls12Only, int timeoutMs) throws IOException {
        long t0 = SystemClock.elapsedRealtime();
        long totalSent = 0;
        for (int i = 0; i < chunkCount; i++) {
            SimpleHttpResponse r = executeHttp11("POST", urlStr, PAYLOAD_12K, tcpFactory, doh, tls12Only, null, 0, timeoutMs);
            if (r.code < 200 || r.code >= 500) {
                throw new IOException("Chunk POST HTTP " + r.code);
            }
            totalSent += PAYLOAD_12K.length;
        }
        long elapsed = Math.max(1L, SystemClock.elapsedRealtime() - t0);
        return (totalSent * 1000L) / (elapsed * 1024L);
    }

    /**
     * Direct HTTP/1.1-over-TLS client that ALWAYS creates its TCP socket through {@code tcpFactory}
     * (active ciadpi SOCKS5 or PureJavaMode), connects strictly to the DoH-resolved IPv4 (zero
     * System DNS leak unless {@code doh == null}), preserves exact TLS SNI & hostname verification,
     * and forces {@code Connection: close}.
     */
    private static SimpleHttpResponse executeHttp11(
            String method,
            String urlStr,
            byte[] postBody,
            SocketFactory tcpFactory,
            DoHResolver doh,
            boolean tls12Only,
            String userAgent,
            int maxReadBytes,
            int timeoutMs) throws IOException {
        URL u = new URL(urlStr);
        String host = u.getHost();
        int port = u.getPort() > 0 ? u.getPort() : ("https".equalsIgnoreCase(u.getProtocol()) ? 443 : 80);
        String path = u.getFile();
        if (path == null || path.isEmpty()) {
            path = "/";
        }

        String resolvedIp;
        if (doh != null) {
            List<InetAddress> addrs = doh.lookup(host);
            resolvedIp = firstIpv4(addrs);
            if (resolvedIp == null || resolvedIp.isEmpty()) {
                throw new IOException("DoH returned no IP for " + host);
            }
        } else {
            InetAddress[] sysAddrs = InetAddress.getAllByName(host);
            resolvedIp = firstIpv4(Arrays.asList(sysAddrs));
            if (resolvedIp == null || resolvedIp.isEmpty()) {
                throw new IOException("System DNS returned no IP for " + host);
            }
        }

        Socket tcp = tcpFactory.createSocket();
        SSLSocket tls = null;
        try {
            tcp.setSoTimeout(timeoutMs);
            tcp.connect(new InetSocketAddress(InetAddress.getByName(resolvedIp), port), timeoutMs);
            if ("https".equalsIgnoreCase(u.getProtocol())) {
                SSLSocketFactory base = (SSLSocketFactory) SSLSocketFactory.getDefault();
                tls = (SSLSocket) base.createSocket(tcp, host, port, true);
                tls.setSoTimeout(timeoutMs);
                if (tls12Only) {
                    tls.setEnabledProtocols(new String[] { "TLSv1.2" });
                }
                tls.startHandshake();
                if (!HttpsURLConnection.getDefaultHostnameVerifier().verify(host, tls.getSession())) {
                    throw new IOException("TLS hostname mismatch for " + host);
                }
            }
            Socket active = tls != null ? tls : tcp;
            OutputStream out = active.getOutputStream();
            StringBuilder hdr = new StringBuilder(256);
            hdr.append(method).append(' ').append(path).append(" HTTP/1.1\r\n");
            hdr.append("Host: ").append(host).append("\r\n");
            if (userAgent != null && !userAgent.isEmpty()) {
                hdr.append("User-Agent: ").append(userAgent).append("\r\n");
            }
            if (postBody != null) {
                hdr.append("Content-Type: application/octet-stream\r\n");
                hdr.append("Content-Length: ").append(postBody.length).append("\r\n");
            }
            hdr.append("Accept-Encoding: identity\r\n");
            hdr.append("Connection: close\r\n\r\n");
            out.write(hdr.toString().getBytes(StandardCharsets.ISO_8859_1));
            if (postBody != null && postBody.length > 0) {
                out.write(postBody);
            }
            out.flush();

            InputStream in = active.getInputStream();
            String statusLine = readAsciiLine(in, 4096);
            if (statusLine == null || statusLine.isEmpty()) {
                throw new IOException("Empty HTTP status line from " + host);
            }
            String[] parts = statusLine.split(" ");
            if (parts.length < 2) {
                throw new IOException("Malformed HTTP status line: " + statusLine);
            }
            int code = Integer.parseInt(parts[1].trim());
            long contentLength = -1;
            boolean chunked = false;
            String line;
            int headerCount = 0;
            while ((line = readAsciiLine(in, 8192)) != null && !line.isEmpty() && headerCount++ < 128) {
                int colon = line.indexOf(':');
                if (colon <= 0) continue;
                String k = line.substring(0, colon).trim().toLowerCase(Locale.ROOT);
                String v = line.substring(colon + 1).trim();
                if ("content-length".equals(k)) {
                    try { contentLength = Long.parseLong(v); } catch (NumberFormatException ignored) {}
                } else if ("transfer-encoding".equals(k) && v.toLowerCase(Locale.ROOT).contains("chunked")) {
                    chunked = true;
                }
            }

            byte[] body = new byte[0];
            if (maxReadBytes > 0 && code != 204 && code != 304) {
                body = readBoundedBody(in, contentLength, chunked, maxReadBytes);
            }
            return new SimpleHttpResponse(code, body);
        } finally {
            try { if (tls != null) tls.close(); } catch (IOException ignored) {}
            try { tcp.close(); } catch (IOException ignored) {}
        }
    }

    private static String readAsciiLine(InputStream in, int maxLen) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream(64);
        int b;
        while ((b = in.read()) != -1) {
            if (b == '\n') break;
            if (b != '\r' && baos.size() < maxLen) {
                baos.write(b);
            }
        }
        if (b == -1 && baos.size() == 0) {
            return null;
        }
        return new String(baos.toByteArray(), StandardCharsets.ISO_8859_1);
    }

    private static byte[] readBoundedBody(InputStream in, long contentLength, boolean chunked, int maxBytes)
            throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(Math.min(16384, maxBytes));
        byte[] buf = new byte[8192];
        if (chunked) {
            while (out.size() < maxBytes) {
                String szLine = readAsciiLine(in, 256);
                if (szLine == null) break;
                int semi = szLine.indexOf(';');
                if (semi >= 0) szLine = szLine.substring(0, semi);
                szLine = szLine.trim();
                if (szLine.isEmpty()) continue;
                int chunkLen;
                try { chunkLen = Integer.parseInt(szLine, 16); } catch (NumberFormatException e) { break; }
                if (chunkLen <= 0) break;
                int rem = chunkLen;
                while (rem > 0 && out.size() < maxBytes) {
                    int want = Math.min(buf.length, Math.min(rem, maxBytes - out.size()));
                    int n = in.read(buf, 0, want);
                    if (n < 0) return out.toByteArray();
                    out.write(buf, 0, n);
                    rem -= n;
                }
                if (rem > 0) break;
                readAsciiLine(in, 64); // trailing CRLF
            }
            return out.toByteArray();
        }
        long remaining = contentLength >= 0 ? Math.min(contentLength, maxBytes) : maxBytes;
        while (remaining > 0) {
            int want = (int) Math.min(buf.length, remaining);
            int n = in.read(buf, 0, want);
            if (n < 0) break;
            out.write(buf, 0, n);
            remaining -= n;
        }
        return out.toByteArray();
    }

    private static String firstIpv4(List<InetAddress> addrs) {
        if (addrs == null) return null;
        for (InetAddress a : addrs) {
            if (a instanceof Inet4Address) return a.getHostAddress();
        }
        return addrs.isEmpty() ? null : addrs.get(0).getHostAddress();
    }

    private static String extractHost(String urlStr, String fallback) {
        try {
            String h = new URL(urlStr).getHost();
            return (h != null && !h.isEmpty()) ? h : fallback;
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    private static boolean isVpnActive(Context ctx) {
        try {
            ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return false;
            Network net = cm.getActiveNetwork();
            if (net == null) return false;
            NetworkCapabilities caps = cm.getNetworkCapabilities(net);
            return caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static String describeTransport(Context ctx) {
        try {
            ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return "unknown";
            Network net = cm.getActiveNetwork();
            if (net == null) return "none";
            NetworkCapabilities caps = cm.getNetworkCapabilities(net);
            if (caps == null) return "unknown";
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return "wifi";
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) return "cellular";
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) return "ethernet";
            return "other";
        } catch (Throwable ignored) {
            return "unknown";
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

    private static ExportedFile exportJson(Context app, String json) {
        String ts = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
        String fileName = "tubr_benchmark_v2_" + ts + ".json";
        byte[] data = json.getBytes(StandardCharsets.UTF_8);

        File cacheFile = new File(app.getCacheDir(), fileName);
        try (FileOutputStream fos = new FileOutputStream(cacheFile)) {
            fos.write(data);
            fos.flush();
        } catch (IOException ignored) {
        }

        String displayPath = cacheFile.getAbsolutePath();
        if (Build.VERSION.SDK_INT >= 29) {
            try {
                ContentResolver cr = app.getContentResolver();
                ContentValues cv = new ContentValues();
                cv.put(MediaStore.Downloads.DISPLAY_NAME, fileName);
                cv.put(MediaStore.Downloads.MIME_TYPE, "application/json");
                cv.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                Uri uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                if (uri != null) {
                    try (OutputStream out = cr.openOutputStream(uri)) {
                        if (out != null) {
                            out.write(data);
                            out.flush();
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
            final JSONObject meta,
            final List<Policy.Measurement> results,
            final ExportedFile exported,
            final String json) {
        List<Policy.Measurement> ranked = Policy.rankPassing(results);
        StringBuilder sb = new StringBuilder();
        sb.append("Saved: ").append(exported.displayPath).append("\n");
        sb.append(String.format(Locale.ROOT,
                "VPN: %s \u00b7 %s \u00b7 %ds \u00b7 AutoTTL: %d\nPassed: %d/%d%s\n\n",
                meta.optBoolean("vpnActive") ? "ON" : "OFF",
                meta.optString("networkTransport"),
                meta.optLong("durationSec"),
                meta.optInt("recommendedAutoTtl"),
                meta.optInt("passedCount"),
                meta.optInt("totalCandidates"),
                meta.optBoolean("cancelled") ? " (cancelled)" : ""));

        if (ranked.isEmpty()) {
            sb.append("No strategy passed on this network. Share the JSON file so we can inspect DNS/AutoTTL/WARP diagnostics.");
        } else {
            int show = Math.min(10, ranked.size());
            sb.append("Top ").append(show).append(":\n");
            for (int i = 0; i < show; i++) {
                Policy.Measurement m = ranked.get(i);
                sb.append(String.format(Locale.ROOT,
                        "%d. %s\n   %d ms \u00b7 64K %d KB/s \u00b7 192K %d KB/s \u00b7 %d/%d pass \u00b7 score %d\n",
                        i + 1, m.name, Math.max(m.webMs, m.ggcPingMs),
                        m.video64kKbps, m.video192kKbps, m.passesOk, m.passesRun, m.score));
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
                .setTitle(s.benchDoneTitle)
                .setView(sv)
                .setPositiveButton(s.benchShare, (d, w) -> shareReport(activity, exported, json))
                .setNegativeButton(android.R.string.ok, null);
        if (!ranked.isEmpty()) {
            final Policy.Measurement best = ranked.get(0);
            b.setNeutralButton(s.benchApplyBest, (d, w) -> {
                // Apply built-in match if present, otherwise keep active strategy and notify user.
                AntiBlockStrategies.Strategy builtIn = null;
                for (AntiBlockStrategies.Strategy st : AntiBlockStrategies.all()) {
                    if (st.id.equals(best.id)) {
                        builtIn = st;
                        break;
                    }
                }
                if (builtIn != null) {
                    AntiBlockPrefs.apply(activity, true, builtIn.id);
                    if (page != null && page.isAdded()) {
                        page.rebuild();
                    }
                    MobileSnackbar.show(activity,
                            String.format(Locale.ROOT, s.enabledFmt, builtIn.shortName,
                                    Math.max(best.webMs, best.ggcPingMs), best.video64kKbps),
                            null, null);
                } else {
                    MobileSnackbar.show(activity,
                            "Winner saved in JSON: " + best.name + " (send file to bake into Tubr!)",
                            null, null);
                }
            });
        }
        b.show();
    }

    private static void dismissQuietly(AlertDialog d) {
        try {
            if (d != null && d.isShowing()) {
                d.dismiss();
            }
        } catch (Throwable ignored) {
        }
    }
}
