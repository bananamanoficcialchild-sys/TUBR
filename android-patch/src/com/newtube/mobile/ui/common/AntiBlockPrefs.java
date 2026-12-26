package com.newtube.mobile.ui.common;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;

import com.liskovsoft.sharedutils.okhttp.AntiBlockHook;
import com.liskovsoft.sharedutils.okhttp.OkHttpManager;
import com.liskovsoft.smartyoutubetv2.common.prefs.GeneralData;
import com.liskovsoft.smartyoutubetv2.common.prefs.PlayerTweaksData;
import com.newtube.mobile.ui.settings.AntiBlockAutoSuggest;

/**
 * Persists and applies the Anti-block toggle and auto-suggest preferences.
 */
public final class AntiBlockPrefs {
    private static final String PREFS_NAME = "newtube_anti_block";
    private static final String KEY_ENABLED = "anti_block_enabled";
    private static final String KEY_SUGGEST_OPT_OUT = "anti_block_suggest_opt_out";
    private static final String KEY_SUGGEST_DISMISSED_MS = "anti_block_suggest_dismissed_ms";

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
        AntiBlockHook.setEnabled(isEnabled(context));
        if (context instanceof Application) {
            AntiBlockAutoSuggest.register((Application) context);
        }
    }

    public static void apply(Context context, boolean enabled) {
        Context app = context.getApplicationContext();
        if (app == null) {
            app = context;
        }
        SharedPreferences.Editor editor = prefs(app).edit().putBoolean(KEY_ENABLED, enabled);
        if (enabled) {
            editor.putBoolean(KEY_SUGGEST_OPT_OUT, false);
        }
        editor.apply();
        AntiBlockHook.setEnabled(enabled);

        PlayerTweaksData tweaks = PlayerTweaksData.instance(app);
        GeneralData generalData = GeneralData.instance(app);
        int dataSource = (enabled || generalData.isProxyEnabled()) ? 1 : 2;
        tweaks.setPlayerDataSource(dataSource);

        // Closing pooled Conscrypt TLS sockets sends close_notify over the network; never run on main thread.
        Thread evictThread = new Thread(OkHttpManager::evictConnections, "anti-block-evict");
        evictThread.setDaemon(true);
        evictThread.start();
    }
}
