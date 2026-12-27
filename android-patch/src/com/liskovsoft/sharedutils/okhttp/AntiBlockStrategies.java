package com.liskovsoft.sharedutils.okhttp;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Curated catalog of 2026 Russian TSPU non-root DPI bypass strategies for embedded ciadpi
 * (hufrea/byedpi @ 306b65d4), plus pure-Java TLS Record-Layer Splitting fallback.
 *
 * <p>Uses domestic RU-whitelisted fake SNIs (ya.ru, vk.com, vk.ru, rutube.ru, ozon.ru, wb.ru),
 * disables UDP association (-U) in TCP SOCKS5 mode, and sets tight TCP/TLS timeouts (-T/-W)
 * so blocked paths trigger fast failover. Zero root-only flags (-S/--md5sig, -Y/--drop-sack, -a).
 */
public final class AntiBlockStrategies {
    public static final String ID_AUTO_CHAIN = "auto_chain";
    public static final String ID_JAVA_TLS_SPLIT = "java_tls_split";

    private static final String[] BASE_PREFIX = new String[] {
            "ciadpi", "-i", "127.0.0.1", "-N", "-U", "-c", "512", "-u", "1800", "-T", "2.5:65536", "-W", "1.5:1:65536"
    };

    public static final class Strategy {
        public final String id;
        public final String shortName;
        public final String category;
        public final boolean useNativeCiadpi;
        private final String[] extraArgs;
        private final String[] args;

        Strategy(String id, String shortName, String category, boolean useNativeCiadpi, String[] extraArgs) {
            this.id = id;
            this.shortName = shortName;
            this.category = category;
            this.useNativeCiadpi = useNativeCiadpi;
            if (!useNativeCiadpi || extraArgs == null) {
                this.extraArgs = new String[0];
                this.args = new String[0];
            } else {
                this.extraArgs = Arrays.copyOf(extraArgs, extraArgs.length);
                String[] full = new String[BASE_PREFIX.length + extraArgs.length];
                System.arraycopy(BASE_PREFIX, 0, full, 0, BASE_PREFIX.length);
                System.arraycopy(extraArgs, 0, full, BASE_PREFIX.length, extraArgs.length);
                this.args = full;
            }
        }

        public String[] getArgs() {
            return Arrays.copyOf(args, args.length);
        }

        public String[] getExtraArgs() {
            return Arrays.copyOf(extraArgs, extraArgs.length);
        }

        public boolean hasAutoGroups() {
            for (String a : args) {
                if ("-A".equals(a) || a.startsWith("-A") || "--auto".equals(a)) {
                    return true;
                }
            }
            return false;
        }
    }

    private static final List<Strategy> ALL = Collections.unmodifiableList(Arrays.asList(
            // --- 1. Existing 13 native strategies (auto_chain first for fast normal toggle) ---
            new Strategy(
                    ID_AUTO_CHAIN,
                    "Smart Multi-Chain (Auto)",
                    "core",
                    true,
                    new String[] {
                            "-o1", "-r1+s", "-At,r,s,c", "-Ls",
                            "-d1", "-s1+s", "-d3+s", "-s6+s", "-d9+s", "-s12+s", "-d15+s", "-s20+s", "-d25+s", "-s30+s",
                            "-At,r,s,c", "-Ls", "-f-1", "-t4", "-n", "ya.ru", "-Qr", "-r1+s",
                            "-At,r,s,c", "-Ls", "-q1+s", "-s1+sm", "-d3+sm", "-r1+s"
                    }
            ),
            new Strategy(
                    "ggc_split_host",
                    "Split-Host GGC Video + Web",
                    "core",
                    true,
                    new String[] {
                            "-H", ":googlevideo.com", "-d1", "-s1+s", "-d3+s", "-s6+s", "-d9+s", "-s12+s", "-d15+s", "-s20+s", "-r1+s",
                            "-At,r,s,c", "-H", ":googlevideo.com", "-o1", "-r1+s",
                            "-An", "-o1", "-At,r,s,c", "-n", "ya.ru", "-Qr", "-f-1", "-t5", "-r1+s"
                    }
            ),
            new Strategy(
                    "oob_tlsrec",
                    "OOB + TLS Record + HTTP Mod",
                    "core",
                    true,
                    new String[] { "-o1", "-r1+s", "-Mh,d,r" }
            ),
            new Strategy(
                    "double_disorder",
                    "Double Disorder (SNI)",
                    "core",
                    true,
                    new String[] { "-d1", "-d1+s" }
            ),
            new Strategy(
                    "tlsrec_split",
                    "Multi TLS Record Split",
                    "core",
                    true,
                    new String[] { "-r1+s", "-s1+s", "-r5+s" }
            ),
            new Strategy(
                    "disoob_sni",
                    "DisOOB at SNI",
                    "core",
                    true,
                    new String[] { "-q1+s" }
            ),
            new Strategy(
                    "mid_sni_disorder",
                    "Middle of SNI + Disorder",
                    "core",
                    true,
                    new String[] { "-s1+sm", "-d3+sm", "-r1+s" }
            ),
            new Strategy(
                    "deep_disorder",
                    "Full Hello Disorder Cascade",
                    "core",
                    true,
                    new String[] { "-d1", "-s1+s", "-d3+s", "-s6+s", "-d9+s", "-s12+s", "-d15+s", "-s20+s", "-s25+s", "-s30+s", "-s35+s" }
            ),
            new Strategy(
                    "fake_ttl3_yaru",
                    "Low-TTL 3 Fake (ya.ru) + TLSRec",
                    "core",
                    true,
                    new String[] { "-f-1", "-t3", "-n", "ya.ru", "-Qr", "-r1+s", "-d1+sm" }
            ),
            new Strategy(
                    "fake_ttl4_google",
                    "Low-TTL 4 Fake (google.com) + Split",
                    "core",
                    true,
                    new String[] { "-f1+s", "-t4", "-n", "google.com", "-Qr" }
            ),
            new Strategy(
                    "fake_ttl5_vk",
                    "Fake SNI (vk.com) + TTL 5 + Auto",
                    "core",
                    true,
                    new String[] { "-n", "vk.com", "-Qr", "-s1+sm", "-f-1", "-t5", "-At,r,s,c", "-Ls", "-d1", "-s3+s", "-s5+s" }
            ),
            new Strategy(
                    "oob_multisplit",
                    "OOB + Multi-Split + TLSRec",
                    "core",
                    true,
                    new String[] { "-o1", "-At,r,s,c", "-Ls", "-s1", "-s5+s", "-s10+s", "-s15+s", "-s20+s", "-r1+s" }
            ),
            new Strategy(
                    "smallbuf_antithrottle",
                    "Small Buffer + DisOOB + Fake (rutube)",
                    "core",
                    true,
                    new String[] { "-b", "1024", "-s1", "-q1", "-At,r,s,c", "-Ls", "-f-1", "-n", "rutube.ru", "-Qr", "-t4", "-r1+sm" }
            ),

            // --- 2. End-of-SNI & Precision TLSRec (8) ---
            new Strategy(
                    "oob_tlsrec_end",
                    "OOB + End-of-SNI TLSRec",
                    "tlsrec_precision",
                    true,
                    new String[] { "-o1", "-r-5+se" }
            ),
            new Strategy(
                    "oob_fake_tlsrec_end",
                    "OOB + Fake -1 + End-of-SNI TLSRec",
                    "tlsrec_precision",
                    true,
                    new String[] { "-o1", "-f-1", "-r-5+se" }
            ),
            new Strategy(
                    "tlsrec_end_disorder",
                    "End-of-SNI TLSRec + Disorder",
                    "tlsrec_precision",
                    true,
                    new String[] { "-r-5+se", "-d1+s" }
            ),
            new Strategy(
                    "tlsrec_sni_mid",
                    "SNI-Mid TLSRec + Split",
                    "tlsrec_precision",
                    true,
                    new String[] { "-r1+sm", "-s1+sm" }
            ),
            new Strategy(
                    "tlsrec_minus1_oob",
                    "TLSRec -1 + OOB",
                    "tlsrec_precision",
                    true,
                    new String[] { "-r-1+s", "-o1+s" }
            ),
            new Strategy(
                    "tlsrec_25_disoob",
                    "DisOOB + TLSRec 25",
                    "tlsrec_precision",
                    true,
                    new String[] { "-q1", "-r25+s" }
            ),
            new Strategy(
                    "tlsrec_20_tlsminor",
                    "TLSRec 20 + TLS Minor 1 + OOB",
                    "tlsrec_precision",
                    true,
                    new String[] { "-r20+s", "-m1", "-o1+s" }
            ),
            new Strategy(
                    "tlsrec_6_oob",
                    "TLSRec 6 + OOB 2 + Split 7 + DisOOB",
                    "tlsrec_precision",
                    true,
                    new String[] { "-r6", "-o2", "-s7", "-q4+s" }
            ),

            // --- 3. Step-Repeat Split & Disorder (6) ---
            new Strategy(
                    "step_split_sm",
                    "Step Split 3:5:2 (SNI mid) + TLSRec",
                    "step_repeat",
                    true,
                    new String[] { "-s3:5:2+sm", "-r1+s" }
            ),
            new Strategy(
                    "step_disorder_s",
                    "Step Disorder 3:5:3 + TLSRec",
                    "step_repeat",
                    true,
                    new String[] { "-d3:5:3+s", "-r1+s" }
            ),
            new Strategy(
                    "step_disorder_sm",
                    "Step Disorder 10:3:4 (SNI mid) + OOB",
                    "step_repeat",
                    true,
                    new String[] { "-d10:3:4+sm", "-o1" }
            ),
            new Strategy(
                    "step_split_tight",
                    "Tight Step Split 1:3:2 + Disorder",
                    "step_repeat",
                    true,
                    new String[] { "-s1:3:2+sm", "-d1+s" }
            ),
            new Strategy(
                    "step_split_wide",
                    "Wide Step Split 5:8:2 + TLSRec",
                    "step_repeat",
                    true,
                    new String[] { "-s5:8:2+sm", "-r1+s" }
            ),
            new Strategy(
                    "step_disorder_multi",
                    "Step Disorder 2:5:2 + OOB",
                    "step_repeat",
                    true,
                    new String[] { "-d2:5:2+s", "-o1+s" }
            ),

            // --- 4. High-TTL Fakes (TTL 6, 7, 8, 12, 15 + Fake Offsets) (9) ---
            new Strategy(
                    "fake_ttl6_yaru",
                    "Fake TTL 6 (ya.ru) + TLSRec",
                    "high_ttl_fake",
                    true,
                    new String[] { "-f-1", "-t6", "-n", "ya.ru", "-Qr", "-r1+s" }
            ),
            new Strategy(
                    "fake_ttl7_vk",
                    "Fake TTL 7 (vk.com) + TLSRec + Dis",
                    "high_ttl_fake",
                    true,
                    new String[] { "-f-1", "-t7", "-n", "vk.com", "-Qr", "-r1+s", "-d1+s" }
            ),
            new Strategy(
                    "fake_ttl8_ozon",
                    "Fake TTL 8 (ozon.ru) + TLSRec + OOB",
                    "high_ttl_fake",
                    true,
                    new String[] { "-f-1", "-t8", "-n", "ozon.ru", "-Qr", "-r1+s", "-o1" }
            ),
            new Strategy(
                    "fake_ttl8_rutube",
                    "Fake TTL 8 (rutube.ru) + Mid Split/Dis",
                    "high_ttl_fake",
                    true,
                    new String[] { "-f-1", "-t8", "-n", "rutube.ru", "-Qr", "-s1+sm", "-d3+sm" }
            ),
            new Strategy(
                    "fake_ttl12_wb",
                    "Fake TTL 12 (wb.ru) + TLSRec",
                    "high_ttl_fake",
                    true,
                    new String[] { "-f-1", "-t12", "-n", "wb.ru", "-Qr", "-r1+s" }
            ),
            new Strategy(
                    "fake_ttl12_yaru_oob",
                    "Fake TTL 12 (ya.ru) + OOB + End TLSRec",
                    "high_ttl_fake",
                    true,
                    new String[] { "-f-1", "-t12", "-n", "ya.ru", "-Qr", "-o1", "-r-5+se" }
            ),
            new Strategy(
                    "fake_ttl15_vk",
                    "Fake TTL 15 (vk.ru) + TLSRec",
                    "high_ttl_fake",
                    true,
                    new String[] { "-f-1", "-t15", "-n", "vk.ru", "-Qr", "-r1+s" }
            ),
            new Strategy(
                    "fake_ttl6_offset4",
                    "Fake TTL 6 + Offset 4 (ya.ru)",
                    "high_ttl_fake",
                    true,
                    new String[] { "-f-1", "-t6", "-O4", "-n", "ya.ru", "-Qr", "-r1+s" }
            ),
            new Strategy(
                    "fake_ttl7_offset1_disoob",
                    "Fake TTL 7 + Offset 1 (vk.com) + DisOOB",
                    "high_ttl_fake",
                    true,
                    new String[] { "-f-1", "-t7", "-O1", "-n", "vk.com", "-Qr", "-q1+s" }
            ),

            // --- 5. TTL-Free Overlap / Offset Fakes (5) ---
            new Strategy(
                    "fake_overlap_neg1",
                    "Overlap Fake -1 + TLSRec + Dis",
                    "overlap_fake",
                    true,
                    new String[] { "-f-1", "-r1+s", "-d1+s" }
            ),
            new Strategy(
                    "fake_overlap_neg43",
                    "Overlap Fake -43 + TLSRec + OOB",
                    "overlap_fake",
                    true,
                    new String[] { "-f-43", "-r1+s", "-o1" }
            ),
            new Strategy(
                    "fake_overlap_neg200",
                    "Overlap Fake -200 + TLSRec + Mid Split",
                    "overlap_fake",
                    true,
                    new String[] { "-f-200", "-r1+s", "-s1+sm" }
            ),
            new Strategy(
                    "fake_overlap_sni_end",
                    "Overlap Fake 64+se + TLSRec + Dis",
                    "overlap_fake",
                    true,
                    new String[] { "-f64+se", "-r1+s", "-d1+s" }
            ),
            new Strategy(
                    "fake_n_sni_tlsmod",
                    "Fake -1 (www.google.com) + OOB + End TLSRec",
                    "overlap_fake",
                    true,
                    new String[] { "-f-1", "-n", "www.google.com", "-Qr", "-o1", "-r-5+se" }
            ),

            // --- 6. DisOOB / OOB / OOB-Byte / TLS Minor Variants (6) ---
            new Strategy(
                    "disoob_split_oob",
                    "DisOOB + Split 25 + OOB 5",
                    "oob_variants",
                    true,
                    new String[] { "-q1+s", "-s25+s", "-o5+s" }
            ),
            new Strategy(
                    "oob_disorder_disoob",
                    "OOB 2 + Disorder 6 + DisOOB 5",
                    "oob_variants",
                    true,
                    new String[] { "-o2", "-d6+s", "-q5+s" }
            ),
            new Strategy(
                    "split_disorder_oob",
                    "Split 1 + Disorder 3 + OOB 1",
                    "oob_variants",
                    true,
                    new String[] { "-s1+s", "-d3+s", "-o1+s" }
            ),
            new Strategy(
                    "oob_e1_tlsrec",
                    "OOB ('a') + TLSRec",
                    "oob_variants",
                    true,
                    new String[] { "-o1", "-e", "a", "-r1+s" }
            ),
            new Strategy(
                    "disoob_e1_disorder",
                    "DisOOB ('a') + Disorder + TLSRec",
                    "oob_variants",
                    true,
                    new String[] { "-q1+s", "-e", "a", "-d1+s", "-r1+s" }
            ),
            new Strategy(
                    "oob_tlsminor2",
                    "OOB + TLS Minor 2 + TLSRec",
                    "oob_variants",
                    true,
                    new String[] { "-o1+s", "-m2", "-r1+s" }
            ),

            // --- 7. Buffer & Split-Host GGC Specialized Combos (3) ---
            new Strategy(
                    "buf4500_oob_tlsrec",
                    "Buf 4500 + OOB + End TLSRec + Dis",
                    "ggc_combo",
                    true,
                    new String[] { "-b", "4500", "-o1", "-r-5+se", "-d1+s" }
            ),
            new Strategy(
                    "ggc_fast_oob_fake",
                    "GGC OOB/End-TLSRec + Web Fake TTL 8",
                    "ggc_combo",
                    true,
                    new String[] {
                            "-H", ":googlevideo.com", "-o1", "-r-5+se", "-d1+s",
                            "-An", "-f-1", "-t8", "-n", "ya.ru", "-Qr", "-r1+s"
                    }
            ),
            new Strategy(
                    "ggc_step_disorder",
                    "GGC Step Disorder + Web OOB/End-TLSRec",
                    "ggc_combo",
                    true,
                    new String[] {
                            "-H", ":googlevideo.com", "-d3:5:3+s", "-r1+s",
                            "-An", "-o1", "-r-5+se"
                    }
            ),

            // --- 8. Pure-Java fallback (always last) ---
            new Strategy(
                    ID_JAVA_TLS_SPLIT,
                    "Pure TLS Record Split (Fallback)",
                    "fallback",
                    false,
                    null
            )
    ));

    private AntiBlockStrategies() {
    }

    public static List<Strategy> all() {
        return ALL;
    }

    public static Strategy defaultStrategy() {
        return ALL.get(0);
    }

    public static Strategy byId(String id) {
        if (id != null && !id.isEmpty()) {
            for (Strategy s : ALL) {
                if (s.id.equals(id)) {
                    return s;
                }
            }
        }
        return defaultStrategy();
    }

    public static List<Strategy> orderedWithPreferredFirst(String preferredId) {
        List<Strategy> ordered = new ArrayList<>(ALL.size());
        Strategy preferred = byId(preferredId);
        ordered.add(preferred);
        for (Strategy s : ALL) {
            if (!s.id.equals(preferred.id)) {
                ordered.add(s);
            }
        }
        return ordered;
    }
}
