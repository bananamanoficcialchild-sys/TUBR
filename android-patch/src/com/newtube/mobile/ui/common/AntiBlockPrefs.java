package com.newtube.mobile.ui.common;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.os.Build;

import com.liskovsoft.sharedutils.okhttp.AntiBlockHook;
import com.liskovsoft.sharedutils.okhttp.AntiBlockStrategies;
import com.liskovsoft.sharedutils.okhttp.NativeCiadpi;
import com.liskovsoft.sharedutils.okhttp.OkHttpManager;
import com.liskovsoft.smartyoutubetv2.common.prefs.GeneralData;
import com.liskovsoft.smartyoutubetv2.common.prefs.PlayerTweaksData;
import com.newtube.mobile.ui.settings.AntiBlockAutoSuggest;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Persists and applies the Anti-block toggle, selected bypass strategy, network-change recovery
 * callback, and auto-suggest preferences.
 */
public final class AntiBlockPrefs {
    private static final String PREFS_NAME = "newtube_anti_block";
    private static final String KEY_ENABLED = "anti_block_enabled";
    private static final String KEY_STRATEGY_ID = "anti_block_strategy_id";
    private static final String KEY_SUGGEST_OPT_OUT = "anti_block_suggest_opt_out";
    private static final String KEY_SUGGEST_DISMISSED_MS = "anti_block_suggest_dismissed_ms";

    private static final AtomicBoolean sNetCallbackRegistered = new AtomicBoolean(false);
    private static volatile long sLastNetworkHandle = 0L;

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

    public static void init(Context context) {
        String strategyId = getStrategyId(context);
        NativeCiadpi.setConfiguredStrategy(strategyId);
        AntiBlockHook.setStrategyId(strategyId);
        AntiBlockHook.setEnabled(isEnabled(context));
        registerNetworkCallback(context);
        if (context instanceof Application) {
            AntiBlockAutoSuggest.register((Application) context);
        }
    }

    private static void registerNetworkCallback(Context context) {
        if (Build.VERSION.SDK_INT < 24 || !sNetCallbackRegistered.compareAndSet(false, true)) {
            return;
        }
        try {
            Context app = context.getApplicationContext();
            if (app == null) {
                app = context;
            }
            ConnectivityManager cm = (ConnectivityManager) app.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) {
                return;
            }
            cm.registerDefaultNetworkCallback(new ConnectivityManager.NetworkCallback() {
                @Override
                public void onAvailable(Network network) {
                    if (network == null) {
                        return;
                    }
                    long handle = network.getNetworkHandle();
                    long prev = sLastNetworkHandle;
                    sLastNetworkHandle = handle;
                    if (prev != 0L && prev != handle) {
                        AntiBlockHook.onNetworkChanged();
                    }
                }
            });
        } catch (Throwable ignored) {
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

        PlayerTweaksData tweaks = PlayerTweaksData.instance(app);
        GeneralData generalData = GeneralData.instance(app);
        int dataSource = (enabled || generalData.isProxyEnabled()) ? 1 : 2;
        tweaks.setPlayerDataSource(dataSource);
    }
}
