package com.newtube.mobile.ui.settings;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import com.liskovsoft.sharedutils.okhttp.AntiBlockStrategies;
import com.newtube.mobile.ui.common.AntiBlockPrefs;
import com.newtube.mobile.ui.common.MobileSnackbar;

import java.lang.ref.WeakReference;
import java.util.List;
import java.util.Locale;

/**
 * Adds and handles the Anti-block toggle and Bypass strategy picker inside Tubr's Settings
 * (both top-level Connection & bypass section and Advanced -> Network).
 */
public final class AntiBlockSettingsHelper {
    private static WeakReference<SettingsPageFragment> sActivePage;

    private AntiBlockSettingsHelper() {
    }

    public static void setActivePage(SettingsPageFragment page) {
        sActivePage = new WeakReference<>(page);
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
        String strategySummary = String.format(Locale.ROOT, s.strategyRowSummaryFmt, activeName);
        SettingsRow strategyRow = SettingsRow.action(
                s.strategyRowTitle,
                strategySummary,
                page -> showStrategyPicker(page != null && page.isAdded() ? page.requireContext() : context)
        );
        strategyRow.keywords("strategy bypass dpi auto tune ciadpi sni " + s.extraKeywords);
        rows.add(strategyRow);

        // TEMPORARY BENCHMARK MINI-UPDATE (v1.0.12) - DELETE IN v1.0.13
        SettingsRow benchmarkRow = SettingsRow.action(
                s.benchmarkRowTitle,
                s.benchmarkRowSummary,
                page -> AntiBlockBenchmark.launchFromSettings(
                        page != null && page.isAdded() ? page.requireContext() : context, page)
        );
        benchmarkRow.keywords("benchmark test export json report file measure " + s.extraKeywords);
        rows.add(benchmarkRow);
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
        if (fallback instanceof Activity) {
            Activity a = (Activity) fallback;
            if (a.isFinishing() || a.isDestroyed()) {
                return null;
            }
        }
        return fallback;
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
                        runProbeAndApply(uiContext, null, true, true);
                    } else {
                        AntiBlockStrategies.Strategy chosen = strategies.get(which - 1);
                        runProbeAndApply(uiContext, chosen.id, false, false);
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    public static void handleToggle(final Context context, boolean on) {
        final SettingsPageFragment page = getActivePage();
        if (!on) {
            AntiBlockPrefs.apply(context, false);
            if (page != null && page.isAdded()) {
                page.rebuild();
            }
            return;
        }

        // Revert temporarily while testing so Settings shows OFF until a strategy passes.
        if (AntiBlockPrefs.isEnabled(context)) {
            AntiBlockPrefs.apply(context, false);
        }

        runProbeAndApply(context, null, true, false);
    }

    private static void runProbeAndApply(
            final Context context,
            final String fixedStrategyId,
            final boolean autoScanAll,
            final boolean forceScanAll) {
        final Context dialogCtx = resolveUiContext(context);
        if (dialogCtx == null) {
            return;
        }

        final AntiBlockStrings.Pack strings = AntiBlockStrings.get(dialogCtx);
        AlertDialog dialog = null;
        TextView progressLabel = null;
        if (dialogCtx instanceof Activity) {
            int pad = Math.round(24 * dialogCtx.getResources().getDisplayMetrics().density);
            LinearLayout content = new LinearLayout(dialogCtx);
            content.setOrientation(LinearLayout.HORIZONTAL);
            content.setPadding(pad, pad, pad, pad);
            content.setGravity(Gravity.CENTER_VERTICAL);
            content.addView(new ProgressBar(dialogCtx));
            progressLabel = new TextView(dialogCtx);
            progressLabel.setText(strings.testing);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.setMarginStart(Math.round(16 * dialogCtx.getResources().getDisplayMetrics().density));
            content.addView(progressLabel, lp);

            dialog = new AlertDialog.Builder(dialogCtx)
                    .setView(content)
                    .setCancelable(false)
                    .show();
        }

        final AlertDialog testingDialog = dialog;
        final TextView labelView = progressLabel;
        final AntiBlockTester.ProgressCallback progressCb = (index, total, name) -> {
            if (labelView != null) {
                labelView.setText(String.format(Locale.ROOT, strings.testingStrategyFmt, index, total, name));
            }
        };
        final AntiBlockTester.Callback completeCb = result -> {
            if (testingDialog != null) {
                try {
                    if (testingDialog.isShowing()) {
                        testingDialog.dismiss();
                    }
                } catch (IllegalArgumentException ignored) {
                }
            }

            SettingsPageFragment active = getActivePage();
            if (active != null && active.isAdded()) {
                Activity a = active.getActivity();
                if (a == null || a.isFinishing() || a.isDestroyed()) {
                    if (!result.ok) {
                        AntiBlockPrefs.apply(context, false);
                    }
                    return;
                }
            }

            if (result.ok) {
                AntiBlockPrefs.apply(dialogCtx, true, result.strategyId);
                if (active != null && active.isAdded()) {
                    active.rebuild();
                }
                MobileSnackbar.show(dialogCtx,
                        String.format(Locale.ROOT, strings.enabledFmt, result.strategyName, result.latencyMs, result.speedKbps),
                        null, null);
            } else {
                AntiBlockPrefs.apply(dialogCtx, false);
                if (active != null && active.isAdded()) {
                    active.rebuild();
                }
                if (dialogCtx instanceof Activity) {
                    Activity a = (Activity) dialogCtx;
                    if (!a.isFinishing() && !a.isDestroyed()) {
                        String detail = String.format(Locale.ROOT, strings.failedDetailFmt,
                                result.testedCount,
                                result.errorDetail != null ? result.errorDetail : "Unknown");
                        new AlertDialog.Builder(dialogCtx)
                                .setTitle(strings.failedTitle)
                                .setMessage(strings.failedMessage + "\n\n" + detail)
                                .setPositiveButton(android.R.string.ok, null)
                                .show();
                    }
                }
            }
        };

        if (autoScanAll) {
            AntiBlockTester.testAllStrategiesAsync(AntiBlockPrefs.getStrategyId(dialogCtx), forceScanAll, progressCb, completeCb);
        } else {
            AntiBlockTester.testSingleStrategyAsync(fixedStrategyId, progressCb, completeCb);
        }
    }
}
