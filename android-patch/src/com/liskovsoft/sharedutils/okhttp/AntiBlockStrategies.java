package com.liskovsoft.sharedutils.okhttp;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Curated catalog of 2026 Russian TSPU non-root DPI bypass strategies for embedded ciadpi
 * (hufrea/byedpi @ 306b65d4), plus pure-Java TLS Record-Layer Splitting fallback.
 *
 * <p>Uses domestic RU-whitelisted fake SNIs (ya.ru, vk.com, rutube.ru) instead of google.com,
 * disables UDP association (-U) in TCP SOCKS5 mode, and sets tight TCP/TLS timeouts (-T/-W)
 * so blocked paths trigger fast failover.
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
        public final boolean useNativeCiadpi;
        private final String[] args;

        Strategy(String id, String shortName, boolean useNativeCiadpi, String[] extraArgs) {
            this.id = id;
            this.shortName = shortName;
            this.useNativeCiadpi = useNativeCiadpi;
            if (!useNativeCiadpi || extraArgs == null) {
                this.args = new String[0];
            } else {
                String[] full = new String[BASE_PREFIX.length + extraArgs.length];
                System.arraycopy(BASE_PREFIX, 0, full, 0, BASE_PREFIX.length);
                System.arraycopy(extraArgs, 0, full, BASE_PREFIX.length, extraArgs.length);
                this.args = full;
            }
        }

        public String[] getArgs() {
            return Arrays.copyOf(args, args.length);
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
            new Strategy(
                    ID_AUTO_CHAIN,
                    "Smart Multi-Chain (Auto)",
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
                    true,
                    new String[] {
                            "-H", ":googlevideo.com", "-d1", "-s1+s", "-d3+s", "-s6+s", "-d9+s", "-s12+s", "-d15+s", "-s20+s", "-r1+s",
                            "-At,r,s,c", "-H", ":googlevideo.com", "-o1", "-r1+s",
                            "-An", "-o1", "-At,r,s,c", "-n", "ya.ru", "-Qr", "-f-1", "-t5", "-r1+s"
                    }
            ),
            new Strategy(
                    "deep_disorder",
                    "Full Hello Disorder Cascade",
                    true,
                    new String[] { "-d1", "-s1+s", "-d3+s", "-s6+s", "-d9+s", "-s12+s", "-d15+s", "-s20+s", "-s25+s", "-s30+s", "-s35+s" }
            ),
            new Strategy(
                    "oob_tlsrec",
                    "OOB + TLS Record + HTTP Mod",
                    true,
                    new String[] { "-o1", "-r1+s", "-Mh,d,r" }
            ),
            new Strategy(
                    "double_disorder",
                    "Double Disorder (SNI)",
                    true,
                    new String[] { "-d1", "-d1+s" }
            ),
            new Strategy(
                    "tlsrec_split",
                    "Multi TLS Record Split",
                    true,
                    new String[] { "-r1+s", "-s1+s", "-r5+s" }
            ),
            new Strategy(
                    "disoob_sni",
                    "DisOOB at SNI",
                    true,
                    new String[] { "-q1+s" }
            ),
            new Strategy(
                    "mid_sni_disorder",
                    "Middle of SNI + Disorder",
                    true,
                    new String[] { "-s1+sm", "-d3+sm", "-r1+s" }
            ),
            new Strategy(
                    "fake_ttl3_yaru",
                    "Low-TTL 3 Fake (ya.ru) + TLSRec",
                    true,
                    new String[] { "-f-1", "-t3", "-n", "ya.ru", "-Qr", "-r1+s", "-d1+sm" }
            ),
            new Strategy(
                    "fake_ttl4_google",
                    "Low-TTL 4 Fake (google.com) + Split",
                    true,
                    new String[] { "-f1+s", "-t4", "-n", "google.com", "-Qr" }
            ),
            new Strategy(
                    "fake_ttl5_vk",
                    "Fake SNI (vk.com) + TTL 5 + Auto",
                    true,
                    new String[] { "-n", "vk.com", "-Qr", "-s1+sm", "-f-1", "-t5", "-At,r,s,c", "-Ls", "-d1", "-s3+s", "-s5+s" }
            ),
            new Strategy(
                    "oob_multisplit",
                    "OOB + Multi-Split + TLSRec",
                    true,
                    new String[] { "-o1", "-At,r,s,c", "-Ls", "-s1", "-s5+s", "-s10+s", "-s15+s", "-s20+s", "-r1+s" }
            ),
            new Strategy(
                    "smallbuf_antithrottle",
                    "Small Buffer + DisOOB + Fake (rutube)",
                    true,
                    new String[] { "-b", "1024", "-s1", "-q1", "-At,r,s,c", "-Ls", "-f-1", "-n", "rutube.ru", "-Qr", "-t4", "-r1+sm" }
            ),
            new Strategy(
                    ID_JAVA_TLS_SPLIT,
                    "Pure TLS Record Split (Fallback)",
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
