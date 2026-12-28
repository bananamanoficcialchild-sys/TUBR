package com.newtube.mobile.ui.common;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;

import com.liskovsoft.sharedutils.okhttp.AntiBlockHook;
import com.liskovsoft.sharedutils.okhttp.AntiBlockStrategies;
import com.liskovsoft.sharedutils.okhttp.NativeCiadpi;
import com.liskovsoft.smartyoutubetv2.common.prefs.GeneralData;
import com.liskovsoft.smartyoutubetv2.common.prefs.PlayerTweaksData;
import com.newtube.mobile.ui.settings.AntiBlockAutoSuggest;
import com.newtube.mobile.ui.settings.AntiBlockSettingsHelper;
import com.newtube.mobile.ui.settings.AntiBlockStatusBanner;

/**
 * Persists and applies the Anti-block toggle, selected bypass strategy, last verified network
 * signature, background keepalive service, network-change monitor, and auto-suggest preferences.
 */
public final class AntiBlockPrefs {
    private static final String PREFS_NAME = "newtube_anti_block";
    private static final String KEY_ENABLED = "anti_block_enabled";
    private static final String KEY_STRATEGY_ID = "anti_block_strategy_id";
    private static final String KEY_LAST_NETWORK_SIG = "anti_block_last_network_sig";
    private static final String KEY_NET_STRATEGIES = "anti_block_net_strategies";
    private static final int MAX_SAVED_NETWORKS = 20;
    private static final String KEY_SUGGEST_OPT_OUT = "anti_block_suggest_opt_out";
    private static final String KEY_SUGGEST_DISMISSED_MS = "anti_block_suggest_dismissed_ms";
    private static final String KEY_DEV_UPDATES = "developer_updates_enabled";

    private AntiBlockPrefs() {
    }

    private static SharedPreferences prefs(Context context) {
        Context app = context.getApplicationContext();
        if (app == null) {
            app = context;
        }
        return app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public static boolean isEnabled(Context context) {
        return prefs(context).getBoolean(KEY_ENABLED, false);
    }

    public static String getStrategyId(Context context) {
        String saved = prefs(context).getString(KEY_STRATEGY_ID, AntiBlockStrategies.defaultStrategy().id);
        return AntiBlockStrategies.byId(saved).id;
    }

    public static void setStrategyId(Context context, String strategyId) {
        String valid = AntiBlockStrategies.byId(strategyId).id;
        prefs(context).edit().putString(KEY_STRATEGY_ID, valid).apply();
        AntiBlockHook.setStrategyId(valid);
    }

    public static String getLastNetworkSig(Context context) {
        String s = prefs(context).getString(KEY_LAST_NETWORK_SIG, "");
        return s != null ? s : "";
    }

    public static void setLastNetworkSig(Context context, String sig) {
        prefs(context).edit().putString(KEY_LAST_NETWORK_SIG, sig != null ? sig : "").apply();
    }

    public static String getSavedStrategyForNetwork(Context context, String sig) {
        String rawMap = prefs(context).getString(KEY_NET_STRATEGIES, "{}");
        String id = AntiBlockNetworkMonitor.Policy.lookupNetworkStrategy(rawMap, sig);
        if (id == null) {
            return null;
        }
        return AntiBlockStrategies.byId(id).id;
    }

    public static void saveStrategyForNetwork(Context context, String sig, String strategyId) {
        if (sig == null || sig.isEmpty()) {
            return;
        }
        String valid = AntiBlockStrategies.byId(strategyId).id;
        SharedPreferences p = prefs(context);
        String updated = AntiBlockNetworkMonitor.Policy.updateNetworkStrategyMap(
                p.getString(KEY_NET_STRATEGIES, "{}"), sig, valid, MAX_SAVED_NETWORKS);
        p.edit()
                .putString(KEY_LAST_NETWORK_SIG, sig)
                .putString(KEY_NET_STRATEGIES, updated)
                .apply();
    }

    public static boolean isSuggestOptedOut(Context context) {
        return prefs(context).getBoolean(KEY_SUGGEST_OPT_OUT, false);
    }

    public static void setSuggestOptedOut(Context context, boolean optOut) {
        prefs(context).edit().putBoolean(KEY_SUGGEST_OPT_OUT, optOut).apply();
    }

    public static long getSuggestDismissedMs(Context context) {
        return prefs(context).getLong(KEY_SUGGEST_DISMISSED_MS, 0L);
    }

    public static void markSuggestDismissed(Context context, long nowMs) {
        prefs(context).edit().putLong(KEY_SUGGEST_DISMISSED_MS, nowMs).apply();
    }

    public static boolean isDeveloperUpdatesEnabled(Context context) {
        SharedPreferences p = prefs(context);
        if (p.contains(KEY_DEV_UPDATES)) {
            return p.getBoolean(KEY_DEV_UPDATES, false);
        }
        return AntiBlockBuildFlags.isDeveloperBuild();
    }

    public static void setDeveloperUpdatesEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_DEV_UPDATES, enabled).apply();
    }

    public static void init(Context context) {
        String strategyId = getStrategyId(context);
        boolean enabled = isEnabled(context);
        NativeCiadpi.setConfiguredStrategy(strategyId);
        AntiBlockHook.setStrategyId(strategyId);
        AntiBlockHook.setEnabled(enabled);

        if (context instanceof Application) {
            AntiBlockStatusBanner.register((Application) context);
            AntiBlockAutoSuggest.register((Application) context);
        }

        AntiBlockNetworkMonitor.register(context);
        if (enabled) {
            AntiBlockKeepaliveService.sync(context, null, false);
            AntiBlockNetworkMonitor.checkInitialNetworkChange(context);
        }
    }

    public static void apply(Context context, boolean enabled) {
        apply(context, enabled, getStrategyId(context));
    }

    public static void apply(Context context, boolean enabled, String strategyId) {
        Context app = context.getApplicationContext();
        if (app == null) {
            app = context;
        }
        String validStrategyId = AntiBlockStrategies.byId(strategyId).id;
        SharedPreferences.Editor editor = prefs(app).edit()
                .putBoolean(KEY_ENABLED, enabled)
                .putString(KEY_STRATEGY_ID, validStrategyId);
        if (enabled) {
            editor.putBoolean(KEY_SUGGEST_OPT_OUT, false);
        }
        editor.apply();

        AntiBlockHook.applyState(enabled, validStrategyId);
        AntiBlockKeepaliveService.sync(app, null, AntiBlockSettingsHelper.isScanning());

        PlayerTweaksData tweaks = PlayerTweaksData.instance(app);
        GeneralData generalData = GeneralData.instance(app);
        int dataSource = (enabled || generalData.isProxyEnabled()) ? 1 : 2;
        tweaks.setPlayerDataSource(dataSource);
    }
}
