package com.newtube.mobile.ui.settings;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;

import com.liskovsoft.sharedutils.okhttp.AntiBlockHook;
import com.liskovsoft.sharedutils.okhttp.AntiBlockStrategies;
import com.liskovsoft.sharedutils.okhttp.NativeCiadpi;
import com.newtube.mobile.ui.common.AntiBlockKeepaliveService;
import com.newtube.mobile.ui.common.AntiBlockNetworkMonitor;
import com.newtube.mobile.ui.common.AntiBlockPrefs;
import com.newtube.mobile.ui.common.MobileSnackbar;

import java.lang.ref.WeakReference;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Adds and handles the Anti-block toggle and Bypass strategy picker inside Tubr's Settings.
 * Uses the non-blocking bottom selector bar accent progress fill (AntiBlockStatusBanner),
 * keeps running in the background via AntiBlockKeepaliveService even when the app is closed,
 * and automatically rescans all 5 strategies on network/provider changes while remembering
 * the winning strategy for each network.
 */
public final class AntiBlockSettingsHelper {
    private static WeakReference<SettingsPageFragment> sActivePage;
    private static final AtomicBoolean sScanning = new AtomicBoolean(false);
    private static final AtomicInteger sScanGeneration = new AtomicInteger(0);
    private static volatile String sScanningSummary = "";
    private static volatile String sPendingNetworkRescanSig = null;

    private AntiBlockSettingsHelper() {
    }

    public static void setActivePage(SettingsPageFragment page) {
        sActivePage = new WeakReference<>(page);
    }

    public static boolean isScanning() {
        return sScanning.get();
    }

    private static SettingsPageFragment getActivePage() {
        WeakReference<SettingsPageFragment> ref = sActivePage;
        return ref != null ? ref.get() : null;
    }

    public static void appendTopLevelSection(final Context context, List<SettingsRow> rows) {
        AntiBlockStrings.Pack s = AntiBlockStrings.get(context);
        rows.add(SettingsRow.header(s.sectionHeader));
        appendRow(context, rows);
        rows.add(SettingsRow.divider());
    }

    public static void appendRow(final Context context, List<SettingsRow> rows) {
        AntiBlockStrings.Pack s = AntiBlockStrings.get(context);
        SettingsRow toggleRow = SettingsRow.toggle(
                s.title,
                s.summary,
                () -> AntiBlockPrefs.isEnabled(context),
                on -> handleToggle(context, on)
        );
        toggleRow.keywords("anti block antiblock russia dpi bypass vpn throttle unblock slow " + s.extraKeywords);
        rows.add(toggleRow);

        String activeName = AntiBlockStrategies.byId(AntiBlockPrefs.getStrategyId(context)).shortName;
        String strategySummary = (sScanning.get() && !sScanningSummary.isEmpty())
                ? sScanningSummary
                : String.format(Locale.ROOT, s.strategyRowSummaryFmt, activeName);
        SettingsRow strategyRow = SettingsRow.action(
                s.strategyRowTitle,
                strategySummary,
                page -> showStrategyPicker(page != null && page.isAdded() ? page.requireContext() : context)
        );
        strategyRow.keywords("strategy bypass dpi auto tune ciadpi sni " + s.extraKeywords);
        rows.add(strategyRow);

        if (com.newtube.mobile.ui.common.AntiBlockBuildFlags.isDeveloperBuild()) {
            SettingsRow benchRow = SettingsRow.action(
                    s.benchRowTitle,
                    s.benchRowSummary,
                    page -> AntiBlockBenchmark.showConfirmAndRun(
                            page != null && page.isAdded() ? page.getActivity() : resolveUiContext(context),
                            page != null ? page : getActivePage())
            );
            benchRow.keywords("benchmark test export json stats developer experimental dpi " + s.extraKeywords);
            rows.add(benchRow);
        }
    }

    public static void appendDeveloperUpdatesRow(final Context context, List<SettingsRow> rows) {
        AntiBlockStrings.Pack s = AntiBlockStrings.get(context);
        SettingsRow devRow = SettingsRow.toggle(
                s.devUpdatesTitle,
                s.devUpdatesSummary,
                () -> AntiBlockPrefs.isDeveloperUpdatesEnabled(context),
                on -> AntiBlockPrefs.setDeveloperUpdatesEnabled(context, on)
        );
        devRow.keywords("developer experimental beta updates channel benchmark " + s.extraKeywords);
        rows.add(devRow);
    }

    public static void appendShortsPlaybackRow(final Context context, List<SettingsRow> rows) {
        AntiBlockStrings.Pack s = AntiBlockStrings.get(context);
        SettingsRow shortsBgRow = SettingsRow.toggle(
                s.shortsBgTitle,
                s.shortsBgSummary,
                () -> com.newtube.mobile.ui.common.ShortsHelper.isBackgroundShortsEnabled(context),
                on -> com.newtube.mobile.ui.common.ShortsHelper.setBackgroundShortsEnabled(context, on)
        );
        shortsBgRow.keywords("shorts background screen off pause play " + s.extraKeywords);
        rows.add(shortsBgRow);
    }

    public static int proxyDataSource(Context context, boolean proxyOn) {
        return (proxyOn || AntiBlockPrefs.isEnabled(context)) ? 1 : 2;
    }

    private static Context resolveUiContext(Context fallback) {
        SettingsPageFragment page = getActivePage();
        if (page != null && page.isAdded()) {
            Activity a = page.getActivity();
            if (a != null && !a.isFinishing() && !a.isDestroyed()) {
                return page.requireContext();
            }
            return null;
        }
        Activity bannerAct = AntiBlockStatusBanner.getCurrentActivity();
        if (bannerAct != null) {
            return bannerAct;
        }
        if (fallback instanceof Activity) {
            Activity a = (Activity) fallback;
            if (a.isFinishing() || a.isDestroyed()) {
                return null;
            }
        }
        return fallback;
    }

    private static Context appCtx(Context context) {
        Context app = context.getApplicationContext();
        return app != null ? app : context;
    }

    public static void showStrategyPicker(final Context context) {
        final Context uiContext = resolveUiContext(context);
        if (!(uiContext instanceof Activity)) {
            return;
        }
        final AntiBlockStrings.Pack s = AntiBlockStrings.get(uiContext);
        final List<AntiBlockStrategies.Strategy> strategies = AntiBlockStrategies.all();
        final String currentId = AntiBlockPrefs.getStrategyId(uiContext);

        final CharSequence[] labels = new CharSequence[strategies.size() + 1];
        labels[0] = s.strategyAutoFind;
        for (int i = 0; i < strategies.size(); i++) {
            AntiBlockStrategies.Strategy st = strategies.get(i);
            String prefix = st.id.equals(currentId) ? "\u2713 " : "";
            labels[i + 1] = prefix + st.shortName;
        }

        new AlertDialog.Builder(uiContext)
                .setTitle(s.strategyPickerTitle)
                .setItems(labels, (dialog, which) -> {
                    if (which == 0) {
                        runProbeAndApply(appCtx(uiContext), uiContext, null, true, true, false, null, null);
                    } else {
                        AntiBlockStrategies.Strategy chosen = strategies.get(which - 1);
                        runProbeAndApply(appCtx(uiContext), uiContext, chosen.id, false, false, false, null, null);
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    public static void handleToggle(final Context context, boolean on) {
        final Context app = appCtx(context);
        final SettingsPageFragment page = getActivePage();
        if (!on) {
            sScanGeneration.incrementAndGet();
            sPendingNetworkRescanSig = null;
            sScanning.set(false);
            sScanningSummary = "";
            AntiBlockStatusBanner.hide();
            AntiBlockPrefs.apply(app, false);
            if (page != null && page.isAdded()) {
                page.rebuild();
            }
            return;
        }

        // Revert temporarily while testing so Settings shows OFF until a strategy passes.
        if (AntiBlockPrefs.isEnabled(app)) {
            AntiBlockPrefs.apply(app, false);
        }

        runProbeAndApply(app, context, null, true, false, false, null, null);
    }

    /**
     * Triggered by AntiBlockNetworkMonitor when the user moves to a different Wi-Fi network,
     * switches mobile carrier, switches Wi-Fi <-> Cellular, or toggles VPN.
     * Pre-applies any remembered winning strategy for the target network right away, then scans
     * all 5 strategies in the background without blocking the UI or turning Anti-block off.
     */
    public static void triggerBackgroundNetworkRescan(final Context context, final String newSig) {
        if (context == null || newSig == null || newSig.isEmpty()) {
            return;
        }
        final Context app = appCtx(context);
        if (!AntiBlockPrefs.isEnabled(app)) {
            return;
        }
        if (sScanning.get()) {
            sPendingNetworkRescanSig = newSig;
            return;
        }

        String remembered = AntiBlockPrefs.getSavedStrategyForNetwork(app, newSig);
        if (remembered != null && !remembered.equals(AntiBlockPrefs.getStrategyId(app))) {
            AntiBlockHook.setStrategyId(remembered);
        }
        runProbeAndApply(app, null, null, true, true, true, newSig, remembered);
    }

    private static void rebuildSettingsIfVisible() {
        SettingsPageFragment active = getActivePage();
        if (active != null && active.isAdded()) {
            Activity a = active.getActivity();
            if (a != null && !a.isFinishing() && !a.isDestroyed()) {
                active.rebuild();
            }
        }
    }

    private static void runProbeAndApply(
            final Context app,
            final Context uiFallback,
            final String fixedStrategyId,
            final boolean autoScanAll,
            final boolean forceScanAll,
            final boolean isAutoNetworkRescan,
            final String targetNetworkSig,
            final String preferredStrategyOverride) {
        final int generation = sScanGeneration.incrementAndGet();
        sScanning.set(true);

        final AntiBlockStrings.Pack strings = AntiBlockStrings.get(app);
        final String resolvedSig = (targetNetworkSig != null && !targetNetworkSig.isEmpty())
                ? targetNetworkSig
                : AntiBlockNetworkMonitor.captureCurrentSignature(app);

        final String startText = strings.testing;
        sScanningSummary = startText;
        AntiBlockStatusBanner.show(resolveUiContext(uiFallback), startText, 0.12f);
        AntiBlockKeepaliveService.sync(app, startText, true);
        rebuildSettingsIfVisible();

        final AntiBlockTester.ProgressCallback progressCb = (index, total, name) -> {
            if (generation != sScanGeneration.get()) {
                return;
            }
            float progress = Math.min(0.92f, Math.max(0.12f, (index - 0.35f) / Math.max(1, total)));
            String stepText = isAutoNetworkRescan
                    ? String.format(Locale.ROOT, strings.netSwitchTestingFmt, index, total, name)
                    : String.format(Locale.ROOT, strings.testingStrategyFmt, index, total, name);
            String notifText = String.format(Locale.ROOT, strings.bgNotifScanningFmt, index, total);
            sScanningSummary = stepText;
            AntiBlockStatusBanner.update(stepText, progress);
            AntiBlockKeepaliveService.sync(app, notifText, true);
            rebuildSettingsIfVisible();
        };

        final AntiBlockTester.Callback completeCb = result -> {
            if (generation != sScanGeneration.get()) {
                return;
            }
            sScanning.set(false);
            sScanningSummary = "";

            if (result.ok) {
                AntiBlockStatusBanner.completeAndHide();
                // Always apply on Application context even if Settings/Activity was closed mid-scan.
                AntiBlockPrefs.apply(app, true, result.strategyId);
                String finalSig = !resolvedSig.isEmpty()
                        ? resolvedSig
                        : AntiBlockNetworkMonitor.captureCurrentSignature(app);
                if (!finalSig.isEmpty()) {
                    AntiBlockPrefs.saveStrategyForNetwork(app, finalSig, result.strategyId);
                }
                AntiBlockKeepaliveService.sync(app, null, false);
                rebuildSettingsIfVisible();

                Activity uiAct = AntiBlockStatusBanner.getCurrentActivity();
                if (uiAct == null && uiFallback instanceof Activity) {
                    Activity cand = (Activity) uiFallback;
                    if (!cand.isFinishing() && !cand.isDestroyed()) {
                        uiAct = cand;
                    }
                }
                if (uiAct != null) {
                    String msg = isAutoNetworkRescan
                            ? String.format(Locale.ROOT, strings.netSwitchAppliedFmt, result.strategyName, result.latencyMs, result.speedKbps)
                            : String.format(Locale.ROOT, strings.enabledFmt, result.strategyName, result.latencyMs, result.speedKbps);
                    MobileSnackbar.show(uiAct, msg, null, null);
                }
            } else if (isAutoNetworkRescan) {
                // Keep Anti-block ON on its previous/remembered strategy during transient handoff failures.
                AntiBlockStatusBanner.hide();
                if (AntiBlockPrefs.isEnabled(app) && NativeCiadpi.isNativeConfigured()) {
                    Thread restart = new Thread(NativeCiadpi::ensureStartedForConfiguredStrategy, "anti-block-keep");
                    restart.setDaemon(true);
                    restart.start();
                }
                AntiBlockKeepaliveService.sync(app, null, false);
                rebuildSettingsIfVisible();
            } else {
                AntiBlockStatusBanner.hide();
                AntiBlockPrefs.apply(app, false);
                rebuildSettingsIfVisible();

                Activity uiAct = AntiBlockStatusBanner.getCurrentActivity();
                if (uiAct == null && uiFallback instanceof Activity) {
                    Activity cand = (Activity) uiFallback;
                    if (!cand.isFinishing() && !cand.isDestroyed()) {
                        uiAct = cand;
                    }
                }
                if (uiAct != null) {
                    String detail = String.format(Locale.ROOT, strings.failedDetailFmt,
                            result.testedCount,
                            result.errorDetail != null ? result.errorDetail : "Unknown");
                    new AlertDialog.Builder(uiAct)
                            .setTitle(strings.failedTitle)
                            .setMessage(strings.failedMessage + "\n\n" + detail)
                            .setPositiveButton(android.R.string.ok, null)
                            .show();
                }
            }

            // Drain any newer network change that arrived while this scan was running.
            String pendingSig = sPendingNetworkRescanSig;
            sPendingNetworkRescanSig = null;
            if (pendingSig != null && !pendingSig.isEmpty() && AntiBlockPrefs.isEnabled(app)) {
                triggerBackgroundNetworkRescan(app, pendingSig);
            }
        };

        String preferred = (preferredStrategyOverride != null && !preferredStrategyOverride.isEmpty())
                ? preferredStrategyOverride
                : AntiBlockPrefs.getStrategyId(app);
        if (autoScanAll) {
            AntiBlockTester.testAllStrategiesAsync(preferred, forceScanAll, progressCb, completeCb);
        } else {
            AntiBlockTester.testSingleStrategyAsync(fixedStrategyId, progressCb, completeCb);
        }
    }
}
