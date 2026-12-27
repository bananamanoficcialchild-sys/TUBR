package com.liskovsoft.sharedutils.okhttp;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Top 5 non-root Russian TSPU DPI bypass strategies for embedded ciadpi (hufrea/byedpi @ 306b65d4),
 * selected strictly from real-world v1.0.12 MegaFon Russia benchmark measurements (VPN OFF, 52 tested,
 * 6 passed 3/3). Pure-Java TLS Record-Layer Splitting remains built into AntiBlockSocketFactory as
 * an automatic runtime fallback if libciadpi.so fails to start.
 */
public final class AntiBlockStrategies {
    public static final String ID_STEP_SPLIT_WIDE = "step_split_wide";
    public static final String ID_AUTO_CHAIN = "auto_chain";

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
            // #1 (Score 1593, 3/3 pass, GGC 277ms/max 279ms, 64KB 170 KB/s, 192KB 410 KB/s)
            new Strategy(
                    ID_STEP_SPLIT_WIDE,
                    "Wide Step Split 5:8:2 + TLSRec",
                    "step_repeat",
                    true,
                    new String[] { "-s5:8:2+sm", "-r1+s" }
            ),
            // #2 (Score 1519, 3/3 pass, GGC 281ms/max 293ms, 64KB 144 KB/s, 192KB 343 KB/s)
            new Strategy(
                    "step_split_sm",
                    "Step Split 3:5:2 (SNI mid) + TLSRec",
                    "step_repeat",
                    true,
                    new String[] { "-s3:5:2+sm", "-r1+s" }
            ),
            // #3 (Score 1283, 3/3 pass, GGC 385ms/max 414ms, 64KB 70 KB/s, 192KB 147 KB/s)
            new Strategy(
                    "tlsrec_end_disorder",
                    "End-of-SNI TLSRec + Disorder",
                    "tlsrec_precision",
                    true,
                    new String[] { "-r-5+se", "-d1+s" }
            ),
            // #4 (Score 1272, 3/3 pass, GGC 393ms/max 566ms, 64KB 74 KB/s, 192KB 146 KB/s)
            new Strategy(
                    "buf4500_oob_tlsrec",
                    "Buf 4500 + OOB + End TLSRec + Dis",
                    "ggc_combo",
                    true,
                    new String[] { "-b", "4500", "-o1", "-r-5+se", "-d1+s" }
            ),
            // #5 (Score 1248, 3/3 pass, GGC 391ms/max 671ms, 64KB 73 KB/s, 192KB 127 KB/s)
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
