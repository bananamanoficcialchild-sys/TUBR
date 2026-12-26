package com.newtube.mobile.ui.settings;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import com.newtube.mobile.ui.common.AntiBlockPrefs;
import com.newtube.mobile.ui.common.MobileSnackbar;

import java.lang.ref.WeakReference;
import java.util.List;

/**
 * Adds and handles the Anti-block toggle inside v1.17.35's Settings -> Advanced -> Network page.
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
        SettingsRow row = SettingsRow.toggle(
                s.title,
                s.summary,
                () -> AntiBlockPrefs.isEnabled(context),
                on -> handleToggle(context, on)
        );
        row.keywords("anti block antiblock russia dpi bypass vpn throttle unblock slow " + s.extraKeywords);
        rows.add(row);
    }

    public static int proxyDataSource(Context context, boolean proxyOn) {
        return (proxyOn || AntiBlockPrefs.isEnabled(context)) ? 1 : 2;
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

        // Revert temporarily while testing so Settings shows OFF until the probe passes.
        if (AntiBlockPrefs.isEnabled(context)) {
            AntiBlockPrefs.apply(context, false);
        }

        Context uiContext = context;
        if (page != null && page.isAdded()) {
            Activity a = page.getActivity();
            if (a == null || a.isFinishing() || a.isDestroyed()) {
                return;
            }
            uiContext = page.requireContext();
        } else if (uiContext instanceof Activity) {
            Activity a = (Activity) uiContext;
            if (a.isFinishing() || a.isDestroyed()) {
                return;
            }
        }

        final Context dialogCtx = uiContext;
        final AntiBlockStrings.Pack strings = AntiBlockStrings.get(dialogCtx);
        AlertDialog dialog = null;
        if (dialogCtx instanceof Activity) {
            int pad = Math.round(24 * dialogCtx.getResources().getDisplayMetrics().density);
            LinearLayout content = new LinearLayout(dialogCtx);
            content.setOrientation(LinearLayout.HORIZONTAL);
            content.setPadding(pad, pad, pad, pad);
            content.setGravity(Gravity.CENTER_VERTICAL);
            content.addView(new ProgressBar(dialogCtx));
            TextView label = new TextView(dialogCtx);
            label.setText(strings.testing);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.setMarginStart(Math.round(16 * dialogCtx.getResources().getDisplayMetrics().density));
            content.addView(label, lp);

            dialog = new AlertDialog.Builder(dialogCtx)
                    .setView(content)
                    .setCancelable(false)
                    .show();
        }

        final AlertDialog testingDialog = dialog;
        AntiBlockTester.testAsync(result -> {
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
                AntiBlockPrefs.apply(dialogCtx, true);
                if (active != null && active.isAdded()) {
                    active.rebuild();
                }
                MobileSnackbar.show(dialogCtx,
                        String.format(java.util.Locale.ROOT, strings.enabledFmt, result.engineLabel, result.latencyMs, result.speedKbps),
                        null, null);
            } else {
                AntiBlockPrefs.apply(dialogCtx, false);
                if (active != null && active.isAdded()) {
                    active.rebuild();
                }
                if (dialogCtx instanceof Activity) {
                    Activity a = (Activity) dialogCtx;
                    if (!a.isFinishing() && !a.isDestroyed()) {
                        new AlertDialog.Builder(dialogCtx)
                                .setTitle(strings.failedTitle)
                                .setMessage(strings.failedMessage)
                                .setPositiveButton(android.R.string.ok, null)
                                .show();
                    }
                }
            }
        });
    }
}
