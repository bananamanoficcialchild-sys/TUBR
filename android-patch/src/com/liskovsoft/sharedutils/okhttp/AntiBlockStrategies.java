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
            "ciadpi", "-i", "127.0.0.1", "-N", "-U", "-c", "256", "-T", "3", "-W", "2:3:0"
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
                            "-o1", "-At,r,s,c", "-r1+s", "-d1",
                            "-At,r,s,c", "-n", "ya.ru", "-Qr", "-f-1", "-t6", "-r1+s",
                            "-At,r,s,c", "-q1", "-s4", "-r3+s"
                    }
            ),
            new Strategy(
                    "disorder_tlsrec",
                    "Disorder + TLS Record Split",
                    true,
                    new String[] { "-d1", "-d3:5:3+s", "-r1+s" }
            ),
            new Strategy(
                    "oob_multisplit",
                    "OOB + Multi-Split + TLSRec",
                    true,
                    new String[] { "-o1", "-At,r,s,c", "-s1", "-s5+s", "-s10+s", "-s15+s", "-s20+s", "-r1+s" }
            ),
            new Strategy(
                    "fake_yaru_tlsrec",
                    "Fake SNI (ya.ru) + TLSRec + Disorder",
                    true,
                    new String[] { "-n", "ya.ru", "-Qr", "-f-1", "-t6", "-r1+s", "-d1+sm" }
            ),
            new Strategy(
                    "fake_vk_split",
                    "Fake SNI (vk.com) + Low TTL + Split",
                    true,
                    new String[] { "-n", "vk.com", "-Qr", "-s1+sm", "-f-204", "-t5", "-At,r,s,c", "-d1", "-s3+s", "-s5+s" }
            ),
            new Strategy(
                    "disoob_multisplit",
                    "DisOOB + Multi-Split + HTTP Mod",
                    true,
                    new String[] { "-q2", "-s4", "-s3+s", "-r3+s", "-s5+s", "-s6+s", "-s7+s", "-s9+s", "-Mh,d,r" }
            ),
            new Strategy(
                    "deep_disorder",
                    "Deep Disorder Cascade (Beeline/MTS)",
                    true,
                    new String[] { "-d1", "-s1+s", "-d3+s", "-s6+s", "-s9+s", "-s12+s", "-s15+s", "-s20+s", "-s25+s", "-s30+s", "-s35+s" }
            ),
            new Strategy(
                    "disoob_fake_ttl6",
                    "DisOOB + OOB + Fake SNI (ya.ru)",
                    true,
                    new String[] { "-q1+s", "-o5+s", "-s14+s", "-s29+s", "-s30+s", "-f-1", "-n", "ya.ru", "-Qr", "-t6" }
            ),
            new Strategy(
                    "oob_rev_fake",
                    "OOB Reverse TLSRec + Fake",
                    true,
                    new String[] { "-o1", "-r1+se", "-At,r,s,c", "-d1", "-n", "ya.ru", "-Qr", "-f-1", "-t5" }
            ),
            new Strategy(
                    "smallbuf_antithrottle",
                    "Small Buffer + DisOOB + Fake (rutube)",
                    true,
                    new String[] { "-b", "1024", "-s1", "-q1", "-At,r,s,c", "-f-1", "-n", "rutube.ru", "-Qr", "-t6", "-r1+sm" }
            ),
            new Strategy(
                    "aggressive_ttl4",
                    "Aggressive Fake + Disorder + TTL 4",
                    true,
                    new String[] { "-d1", "-s1+s", "-o2+s", "-r1+s", "-e", "1", "-m", "1", "-f-1", "-n", "ya.ru", "-Qr", "-t4" }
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
