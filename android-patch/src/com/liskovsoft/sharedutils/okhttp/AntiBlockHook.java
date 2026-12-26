package com.liskovsoft.sharedutils.okhttp;

import com.liskovsoft.sharedutils.prefs.GlobalPreferences;

import java.io.IOException;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;
import java.util.concurrent.TimeUnit;

import okhttp3.Dns;
import okhttp3.Interceptor;
import okhttp3.OkHttpClient;
import okhttp3.Response;

/**
 * Dynamic Anti-block coordinator hooked into OkHttpCommons, MediaHttpClient, Media3SourceFactory
 * (Cronet/QUIC bypass), and GlideOkHttpUrlLoader (thumbnails/avatars).
 * Checking {@link #isEnabled()} dynamically means cached OkHttpClient instances immediately pick
 * up toggling, strategy changes, and network transitions without restarting the app.
 */
public final class AntiBlockHook {
    private static volatile boolean sEnabled = false;
    private static volatile String sStrategyId = AntiBlockStrategies.defaultStrategy().id;
    private static final AntiBlockSocketFactory.DynamicAntiBlockSocketFactory SOCKET_FACTORY =
            new AntiBlockSocketFactory.DynamicAntiBlockSocketFactory();
    private static volatile Dns sGoogleDns;
    private static volatile DoHResolver sDohDns;

    private AntiBlockHook() {
    }

    public static void setEnabled(boolean enabled) {
        sEnabled = enabled;
        if (enabled) {
            Thread startThread = new Thread(NativeCiadpi::ensureStartedForConfiguredStrategy, "anti-block-start");
            startThread.setDaemon(true);
            startThread.start();
        } else {
            Thread stopThread = new Thread(NativeCiadpi::stop, "anti-block-stop");
            stopThread.setDaemon(true);
            stopThread.start();
        }
    }

    public static boolean isEnabled() {
        return sEnabled;
    }

    /** Called by Media3SourceFactory.shouldBypassCronet to disable QUIC/HTTP3 (UDP:443) when Anti-block is ON. */
    public static boolean shouldBypassCronet() {
        return sEnabled;
    }

    public static String getStrategyId() {
        return sStrategyId;
    }

    public static void setStrategyId(String strategyId) {
        AntiBlockStrategies.Strategy s = AntiBlockStrategies.byId(strategyId);
        sStrategyId = s.id;
        DoHResolver doh = sDohDns;
        if (doh != null) {
            doh.clearCache();
        }
        Thread cfgThread = new Thread(() -> {
            NativeCiadpi.setConfiguredStrategy(s.id);
            if (sEnabled) {
                if (s.useNativeCiadpi && !NativeCiadpi.isRunning()) {
                    NativeCiadpi.ensureStartedForConfiguredStrategy();
                }
                OkHttpManager.evictConnections();
            }
        }, "anti-block-strategy");
        cfgThread.setDaemon(true);
        cfgThread.start();
    }

    public static void applyState(boolean enabled, String strategyId) {
        AntiBlockStrategies.Strategy s = AntiBlockStrategies.byId(strategyId);
        boolean strategyChanged = !s.id.equals(sStrategyId);
        sStrategyId = s.id;
        sEnabled = enabled;
        if (strategyChanged) {
            clearDnsCache();
        }
        Thread applyThread = new Thread(() -> {
            NativeCiadpi.setConfiguredStrategy(s.id);
            if (enabled) {
                if (s.useNativeCiadpi) {
                    NativeCiadpi.ensureStartedForConfiguredStrategy();
                } else {
                    NativeCiadpi.stop();
                }
            } else {
                NativeCiadpi.stop();
            }
            OkHttpManager.evictConnections();
        }, "anti-block-apply");
        applyThread.setDaemon(true);
        applyThread.start();
    }

    public static void clearDnsCache() {
        DoHResolver doh = sDohDns;
        if (doh != null) {
            doh.clearCache();
        }
    }

    /** Flushes stale DNS cache, ciadpi IP-strategy cache, and pooled sockets on Wi-Fi <-> cellular switch. */
    public static void onNetworkChanged() {
        clearDnsCache();
        if (!sEnabled) {
            return;
        }
        Thread recoverThread = new Thread(() -> {
            if (NativeCiadpi.isNativeConfigured()) {
                NativeCiadpi.restartForConfiguredStrategy();
            }
            OkHttpManager.evictConnections();
        }, "anti-block-netchange");
        recoverThread.setDaemon(true);
        recoverThread.start();
    }

    private static Dns googleDns() {
        Dns dns = sGoogleDns;
        if (dns == null) {
            synchronized (AntiBlockHook.class) {
                dns = sGoogleDns;
                if (dns == null) {
                    dns = PublicDnsResolver.google();
                    sGoogleDns = dns;
                }
            }
        }
        return dns;
    }

    static Dns dohDns() {
        DoHResolver dns = sDohDns;
        if (dns == null) {
            synchronized (AntiBlockHook.class) {
                dns = sDohDns;
                if (dns == null) {
                    dns = new DoHResolver(googleDns());
                    sDohDns = dns;
                }
            }
        }
        return dns;
    }

    /**
     * Replaces OkHttpCommons.setupBuilder's DNS switch while preserving exact stock behavior when
     * Anti-block is OFF, and layering DynamicAntiBlockSocketFactory + Encrypted DoH when ON.
     */
    public static void configureApiBuilder(OkHttpClient.Builder builder) {
        Dns stockDns = Dns.SYSTEM;
        if (GlobalPreferences.sInstance != null) {
            int dnsType = GlobalPreferences.sInstance.getPreferredDnsType();
            if (dnsType == GlobalPreferences.DNS_TYPE_IPV4) {
                stockDns = new OkHttpDNSSelector(OkHttpDNSSelector.IPvMode.IPV4_FIRST);
            } else if (dnsType == GlobalPreferences.DNS_TYPE_GOOGLE) {
                stockDns = googleDns();
            }
        }
        builder.dns(new DynamicAntiBlockDns(stockDns));
        builder.socketFactory = SOCKET_FACTORY;
    }

    public static void configureMediaBuilder(OkHttpClient.Builder builder) {
        builder.socketFactory = SOCKET_FACTORY;
        builder.addInterceptor(new AntiBlockMediaTimeoutInterceptor());
    }

    public static Dns getMediaUpstreamDns() {
        return new DynamicAntiBlockDns(Dns.SYSTEM);
    }

    static final class AntiBlockMediaTimeoutInterceptor implements Interceptor {
        @Override
        public Response intercept(Chain chain) throws IOException {
            if (sEnabled) {
                return chain
                        .withConnectTimeout(15, TimeUnit.SECONDS)
                        .withReadTimeout(15, TimeUnit.SECONDS)
                        .withWriteTimeout(15, TimeUnit.SECONDS)
                        .proceed(chain.request());
            }
            return chain.proceed(chain.request());
        }
    }

    static final class DynamicAntiBlockDns implements Dns {
        private final Dns mStockDns;

        DynamicAntiBlockDns(Dns stockDns) {
            mStockDns = stockDns;
        }

        @Override
        public List<InetAddress> lookup(String hostname) throws UnknownHostException {
            if (sEnabled) {
                return dohDns().lookup(hostname);
            }
            return mStockDns.lookup(hostname);
        }
    }
}
