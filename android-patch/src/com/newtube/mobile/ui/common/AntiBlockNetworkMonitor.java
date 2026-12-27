package com.newtube.mobile.ui.common;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.RouteInfo;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.telephony.TelephonyManager;

import com.liskovsoft.sharedutils.okhttp.AntiBlockHook;
import com.liskovsoft.sharedutils.okhttp.OkHttpManager;
import com.newtube.mobile.ui.settings.AntiBlockSettingsHelper;

import org.json.JSONException;
import org.json.JSONObject;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Monitors default network and carrier/ISP changes (e.g. cellular <-> Wi-Fi, carrier switch,
 * different Wi-Fi router/ISP, VPN toggle). Saves the last Wi-Fi / network signature and remembers
 * the winning strategy for each network so switching stays smooth while automatically rescanning
 * all 5 strategies in the background when moving to a new network.
 */
public final class AntiBlockNetworkMonitor {
    private static final long DEBOUNCE_MS = 1_500L;
    private static final AtomicBoolean sRegistered = new AtomicBoolean(false);
    private static final ScheduledExecutorService SCHEDULER = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "anti-block-netmon");
        t.setDaemon(true);
        return t;
    });
    private static volatile ScheduledFuture<?> sPendingCheck;

    private AntiBlockNetworkMonitor() {
    }

    /** Pure-Java network signature, rescan decision, and per-network strategy memory (zero Android imports). */
    public static final class Policy {
        private Policy() {
        }

        private static String norm(String s) {
            return s == null ? "" : s.trim().toLowerCase(Locale.ROOT);
        }

        public static String cleanSsid(String raw) {
            if (raw == null) {
                return "";
            }
            String s = raw.trim();
            if (s.length() >= 2 && s.startsWith("\"") && s.endsWith("\"")) {
                s = s.substring(1, s.length() - 1).trim();
            }
            String lower = s.toLowerCase(Locale.ROOT);
            if (lower.isEmpty() || "<unknown ssid>".equals(lower) || "unknown ssid".equals(lower) || "0x".equals(lower)) {
                return "";
            }
            return lower;
        }

        private static boolean isIpv4Literal(String s) {
            if (s == null || s.isEmpty() || s.indexOf(':') >= 0) {
                return false;
            }
            int dots = 0;
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                if (c == '.') {
                    dots++;
                } else if (c < '0' || c > '9') {
                    return false;
                }
            }
            return dots == 3;
        }

        private static String joinSortedDns(List<String> dnsServers) {
            if (dnsServers == null || dnsServers.isEmpty()) {
                return "";
            }
            List<String> v4 = new ArrayList<>();
            List<String> all = new ArrayList<>();
            for (String raw : dnsServers) {
                String n = norm(raw);
                if (n.isEmpty()) {
                    continue;
                }
                if (!all.contains(n)) {
                    all.add(n);
                }
                if (isIpv4Literal(n) && !v4.contains(n)) {
                    v4.add(n);
                }
            }
            List<String> chosen = v4.isEmpty() ? all : v4;
            Collections.sort(chosen);
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < chosen.size(); i++) {
                if (i > 0) sb.append(',');
                sb.append(chosen.get(i));
            }
            return sb.toString();
        }

        public static String buildSignature(
                String transport,
                boolean vpnActive,
                String operatorCode,
                String operatorName,
                String interfaceName,
                String defaultGateway,
                List<String> dnsServers) {
            return buildSignature(transport, vpnActive, operatorCode, operatorName,
                    "", "", interfaceName, defaultGateway, dnsServers);
        }

        public static String buildSignature(
                String transport,
                boolean vpnActive,
                String operatorCode,
                String operatorName,
                String wifiSsid,
                String dhcpServer,
                String interfaceName,
                String defaultGateway,
                List<String> dnsServers) {
            String tr = transport == null ? "" : transport.trim().toUpperCase(Locale.ROOT);
            if (tr.isEmpty() || "NONE".equals(tr) || "UNKNOWN".equals(tr)) {
                return "";
            }
            if (vpnActive) {
                return "VPN|" + tr + "|" + norm(interfaceName) + "|" + norm(defaultGateway);
            }
            if ("CELLULAR".equals(tr)) {
                return "CELLULAR|" + norm(operatorCode) + "|" + norm(operatorName);
            }
            String dnsJoined = joinSortedDns(dnsServers);
            if ("WIFI".equals(tr)) {
                return "WIFI|" + cleanSsid(wifiSsid) + "|" + norm(defaultGateway) + "|" + norm(dhcpServer) + "|" + dnsJoined;
            }
            return tr + "|" + norm(interfaceName) + "|" + norm(defaultGateway) + "|" + dnsJoined;
        }

        public static boolean shouldTriggerRescan(
                boolean antiBlockEnabled,
                String previousVerifiedSig,
                String currentSig) {
            if (!antiBlockEnabled) {
                return false;
            }
            if (currentSig == null || currentSig.isEmpty()) {
                return false;
            }
            if (previousVerifiedSig == null || previousVerifiedSig.isEmpty()) {
                return false;
            }
            return !previousVerifiedSig.equals(currentSig);
        }

        public static String lookupNetworkStrategy(String existingJson, String sig) {
            if (existingJson == null || existingJson.isEmpty() || sig == null || sig.isEmpty()) {
                return null;
            }
            try {
                JSONObject obj = new JSONObject(existingJson);
                if (!obj.has(sig)) {
                    return null;
                }
                String val = obj.optString(sig, "");
                return val.isEmpty() ? null : val;
            } catch (Throwable ignored) {
                return null;
            }
        }

        public static String updateNetworkStrategyMap(
                String existingJson,
                String sig,
                String strategyId,
                int maxEntries) {
            if (sig == null || sig.isEmpty() || strategyId == null || strategyId.isEmpty()) {
                return existingJson != null ? existingJson : "{}";
            }
            int cap = Math.max(1, maxEntries);
            List<String> orderedKeys = new ArrayList<>();
            JSONObject oldObj = null;
            if (existingJson != null && !existingJson.isEmpty()) {
                try {
                    oldObj = new JSONObject(existingJson);
                    Iterator<String> it = oldObj.keys();
                    while (it.hasNext()) {
                        String k = it.next();
                        if (!k.equals(sig)) {
                            orderedKeys.add(k);
                        }
                    }
                } catch (Throwable ignored) {
                    oldObj = null;
                }
            }
            orderedKeys.add(sig);
            int start = Math.max(0, orderedKeys.size() - cap);
            try {
                JSONObject out = new JSONObject();
                for (int i = start; i < orderedKeys.size(); i++) {
                    String k = orderedKeys.get(i);
                    if (k.equals(sig)) {
                        out.put(k, strategyId);
                    } else if (oldObj != null) {
                        String v = oldObj.optString(k, "");
                        if (!v.isEmpty()) {
                            out.put(k, v);
                        }
                    }
                }
                return out.toString();
            } catch (JSONException e) {
                return "{}";
            }
        }
    }

    public static void register(final Context context) {
        if (context == null || Build.VERSION.SDK_INT < 24 || !sRegistered.compareAndSet(false, true)) {
            return;
        }
        final Context app = appCtx(context);
        try {
            ConnectivityManager cm = (ConnectivityManager) app.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) {
                sRegistered.set(false);
                return;
            }
            cm.registerDefaultNetworkCallback(new ConnectivityManager.NetworkCallback() {
                @Override
                public void onAvailable(Network network) {
                    scheduleEvaluate(app);
                }

                @Override
                public void onCapabilitiesChanged(Network network, NetworkCapabilities networkCapabilities) {
                    scheduleEvaluate(app);
                }

                @Override
                public void onLinkPropertiesChanged(Network network, LinkProperties linkProperties) {
                    scheduleEvaluate(app);
                }
            });
        } catch (Throwable ignored) {
            sRegistered.set(false);
        }
    }

    public static void checkInitialNetworkChange(final Context context) {
        if (context == null || !AntiBlockPrefs.isEnabled(context)) {
            return;
        }
        scheduleEvaluate(appCtx(context));
    }

    public static String captureCurrentSignature(Context context) {
        if (context == null) {
            return "";
        }
        try {
            Context app = appCtx(context);
            ConnectivityManager cm = (ConnectivityManager) app.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) {
                return "";
            }
            Network active = cm.getActiveNetwork();
            if (active == null) {
                return "";
            }
            NetworkCapabilities caps = cm.getNetworkCapabilities(active);
            if (caps == null || !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                return "";
            }
            boolean vpnActive = caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN);
            String transport = "OTHER";
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                transport = "WIFI";
            } else if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) {
                transport = "CELLULAR";
            } else if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) {
                transport = "ETHERNET";
            }

            String opCode = "";
            String opName = "";
            String wifiSsid = "";
            if ("CELLULAR".equals(transport)) {
                try {
                    TelephonyManager tm = (TelephonyManager) app.getSystemService(Context.TELEPHONY_SERVICE);
                    if (tm != null) {
                        opCode = tm.getNetworkOperator() != null ? tm.getNetworkOperator() : "";
                        opName = tm.getNetworkOperatorName() != null ? tm.getNetworkOperatorName() : "";
                    }
                } catch (Throwable ignored) {
                }
            } else if ("WIFI".equals(transport)) {
                try {
                    WifiManager wm = (WifiManager) app.getSystemService(Context.WIFI_SERVICE);
                    if (wm != null) {
                        WifiInfo info = wm.getConnectionInfo();
                        if (info != null) {
                            wifiSsid = info.getSSID() != null ? info.getSSID() : "";
                        }
                    }
                } catch (Throwable ignored) {
                }
            }

            String iface = "";
            String gateway = "";
            String dhcpServer = "";
            List<String> dnsList = new ArrayList<>();
            try {
                LinkProperties lp = cm.getLinkProperties(active);
                if (lp != null) {
                    if (lp.getInterfaceName() != null) {
                        iface = lp.getInterfaceName();
                    }
                    if (Build.VERSION.SDK_INT >= 30) {
                        try {
                            Inet4Address dhcp = lp.getDhcpServerAddress();
                            if (dhcp != null && dhcp.getHostAddress() != null) {
                                dhcpServer = dhcp.getHostAddress();
                            }
                        } catch (Throwable ignored) {
                        }
                    }
                    String gwV4 = "";
                    String gwAny = "";
                    List<RouteInfo> routes = lp.getRoutes();
                    if (routes != null) {
                        for (RouteInfo ri : routes) {
                            if (ri != null && ri.isDefaultRoute() && ri.getGateway() != null) {
                                InetAddress g = ri.getGateway();
                                String addr = g.getHostAddress();
                                if (addr == null || addr.isEmpty() || "0.0.0.0".equals(addr) || "::".equals(addr)) {
                                    continue;
                                }
                                if (g instanceof Inet4Address && gwV4.isEmpty()) {
                                    gwV4 = addr;
                                } else if (gwAny.isEmpty()) {
                                    gwAny = addr;
                                }
                            }
                        }
                    }
                    gateway = !gwV4.isEmpty() ? gwV4 : gwAny;

                    List<InetAddress> dns = lp.getDnsServers();
                    if (dns != null) {
                        for (InetAddress d : dns) {
                            if (d != null && d.getHostAddress() != null) {
                                dnsList.add(d.getHostAddress());
                            }
                        }
                    }
                }
            } catch (Throwable ignored) {
            }

            return Policy.buildSignature(transport, vpnActive, opCode, opName, wifiSsid, dhcpServer, iface, gateway, dnsList);
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static void scheduleEvaluate(final Context app) {
        ScheduledFuture<?> prev = sPendingCheck;
        if (prev != null) {
            prev.cancel(false);
        }
        sPendingCheck = SCHEDULER.schedule(() -> evaluateNow(app), DEBOUNCE_MS, TimeUnit.MILLISECONDS);
    }

    private static void evaluateNow(Context app) {
        try {
            if (!AntiBlockPrefs.isEnabled(app)) {
                return;
            }
            String currentSig = captureCurrentSignature(app);
            if (currentSig.isEmpty()) {
                return;
            }
            String lastSig = AntiBlockPrefs.getLastNetworkSig(app);
            if (lastSig.isEmpty()) {
                AntiBlockPrefs.saveStrategyForNetwork(app, currentSig, AntiBlockPrefs.getStrategyId(app));
                return;
            }
            if (!Policy.shouldTriggerRescan(true, lastSig, currentSig)) {
                return;
            }
            AntiBlockHook.clearDnsCache();
            OkHttpManager.evictConnections();
            AntiBlockSettingsHelper.triggerBackgroundNetworkRescan(app, currentSig);
        } catch (Throwable ignored) {
        }
    }

    private static Context appCtx(Context context) {
        Context app = context.getApplicationContext();
        return app != null ? app : context;
    }
}
