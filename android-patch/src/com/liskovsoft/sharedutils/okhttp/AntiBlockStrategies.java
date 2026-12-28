package com.liskovsoft.sharedutils.okhttp;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Top 5 non-root Russian TSPU DPI bypass strategies for embedded ciadpi (hufrea/byedpi @ 306b65d4),
 * selected strictly from real-world v1.0.22 cellular Russia v2 benchmark measurements (VPN OFF,
 * 93 tested, 15 passed 3/3 with zero 192 KiB stalls). All strategies enforce -X (IPv4-only) because
 * carrier system DNS returns IPv6 2001:4860:: addresses and -X cut GGC latency by 90 ms.
 * Pure-Java TLS Record-Layer Splitting remains built into AntiBlockSocketFactory as an automatic
 * runtime fallback if libciadpi.so fails to start.
 */
public final class AntiBlockStrategies {
    public static final String ID_STEP_SPLIT_DENSE = "step_split_dense";
    public static final String ID_STEP_SPLIT_WIDE = "step_split_wide";
    public static final String ID_AUTO_CHAIN = "auto_chain";

    private static final String[] BASE_PREFIX = new String[] {
            "ciadpi", "-i", "127.0.0.1", "-X", "-N", "-U", "-c", "512", "-u", "1800", "-T", "2.5:65536", "-W", "1.5:1:65536"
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
            // #1 (Score 2785, 3/3 pass, web 206ms, GGC 245ms, 64KB 179 KB/s, 192KB 434 KB/s, no stall)
            new Strategy(
                    ID_STEP_SPLIT_DENSE,
                    "Dense Step Split 1:8:1 + TLSRec",
                    "step_repeat",
                    true,
                    new String[] { "-s1:8:1+s", "-r1+s" }
            ),
            // #2 (Score 2778 with -X, 3/3 pass, web 221ms, GGC 250ms, 64KB 163 KB/s, 192KB 428 KB/s, no stall)
            new Strategy(
                    ID_STEP_SPLIT_WIDE,
                    "Wide Step Split 5:8:2 (IPv4) + TLSRec",
                    "step_repeat",
                    true,
                    new String[] { "-s5:8:2+sm", "-r1+s" }
            ),
            // #3 (Score 2709, 3/3 pass, fastest GGC 242ms, web 245ms, 64KB 129 KB/s, 192KB 358 KB/s, no stall)
            new Strategy(
                    "oob1_tlsrec_end",
                    "OOB 1 + End-of-SNI TLSRec",
                    "oob",
                    true,
                    new String[] { "-o1", "-r-5+se" }
            ),
            // #4 (Score 2703, 3/3 pass, tied fastest thumb 43 KB/s, 64KB 140 KB/s, 192KB 360 KB/s, post-connect TCP_MAXSEG=128)
            new Strategy(
                    "kernel_mss128_step",
                    "Kernel MSS 128 + Step Split",
                    "kernel",
                    true,
                    new String[] { "--tubr-mss", "128", "-s5:8:2+sm", "-r1+s" }
            ),
            // #5 (4-family orthogonal failover chain built strictly from 3/3 v2 benchmark winners)
            new Strategy(
                    ID_AUTO_CHAIN,
                    "Smart Multi-Chain (Auto)",
                    "core",
                    true,
                    new String[] {
                            "-s1:8:1+s", "-r1+s", "-At,r,s,c", "-Ls",
                            "-o1", "-r-5+se", "-At,r,s,c", "-Ls",
                            "-r1+s", "-r1+sm", "-s0+s", "-s0+sm", "-s0+se", "-At,r,s,c", "-Ls",
                            "-r-5+se", "-d1+s"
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
