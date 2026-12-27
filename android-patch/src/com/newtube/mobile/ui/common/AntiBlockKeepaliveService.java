package com.newtube.mobile.ui.common;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

import com.liskovsoft.sharedutils.okhttp.AntiBlockStrategies;
import com.liskovsoft.sharedutils.okhttp.NativeCiadpi;
import com.newtube.mobile.ui.settings.AntiBlockSettingsHelper;
import com.newtube.mobile.ui.settings.AntiBlockStrings;

import java.util.Locale;

/**
 * Foreground service keeping Anti-block's local loopback ciadpi proxy, active strategy scans,
 * and network/provider-change monitor alive when Tubr is minimized or closed (swiped from Recents).
 */
public final class AntiBlockKeepaliveService extends Service {
    public static final String ACTION_SYNC = "com.newtube.mobile.antiblock.ACTION_SYNC";
    public static final String ACTION_STOP = "com.newtube.mobile.antiblock.ACTION_STOP";
    public static final String EXTRA_STATUS_TEXT = "status_text";

    private static final String CHANNEL_ID = "tubr_antiblock_bg";
    private static final int NOTIF_ID = 10014;
    private static final int FGS_TYPE_SPECIAL_USE = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE;

    private static volatile boolean sRunning = false;

    public static boolean isRunning() {
        return sRunning;
    }

    public static void sync(Context context, String statusText, boolean scanning) {
        if (context == null) {
            return;
        }
        Context app = context.getApplicationContext();
        if (app == null) {
            app = context;
        }
        boolean keepAlive = scanning || AntiBlockPrefs.isEnabled(app);
        if (!keepAlive) {
            if (sRunning) {
                try {
                    app.stopService(new Intent(app, AntiBlockKeepaliveService.class));
                } catch (Throwable ignored) {
                }
            }
            return;
        }

        Intent intent = new Intent(app, AntiBlockKeepaliveService.class);
        intent.setAction(ACTION_SYNC);
        if (statusText != null && !statusText.isEmpty()) {
            intent.putExtra(EXTRA_STATUS_TEXT, statusText);
        }
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                app.startForegroundService(intent);
            } else {
                app.startService(intent);
            }
        } catch (Throwable ignored) {
            // If Android blocks background FGS start (e.g. cold background), still refresh the notification when running.
            if (sRunning) {
                try {
                    NotificationManager nm = (NotificationManager) app.getSystemService(Context.NOTIFICATION_SERVICE);
                    if (nm != null) {
                        ensureChannel(app, nm);
                        nm.notify(NOTIF_ID, buildNotification(app, statusText));
                    }
                } catch (Throwable ignored2) {
                }
            }
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : ACTION_SYNC;
        String statusText = intent != null ? intent.getStringExtra(EXTRA_STATUS_TEXT) : null;

        // Always promote immediately to satisfy Android's startForegroundService contract before stopping.
        promoteToForeground(statusText);

        boolean shouldStop = ACTION_STOP.equals(action)
                || (!AntiBlockPrefs.isEnabled(this) && !AntiBlockSettingsHelper.isScanning());
        if (shouldStop) {
            sRunning = false;
            try {
                if (Build.VERSION.SDK_INT >= 24) {
                    stopForeground(Service.STOP_FOREGROUND_REMOVE);
                } else {
                    stopForeground(true);
                }
            } catch (Throwable ignored) {
            }
            stopSelf(startId);
            return START_NOT_STICKY;
        }

        sRunning = true;
        Context app = getApplicationContext();
        AntiBlockNetworkMonitor.register(app != null ? app : this);
        if (AntiBlockPrefs.isEnabled(this) && NativeCiadpi.isNativeConfigured() && !NativeCiadpi.isRunning()) {
            Thread t = new Thread(NativeCiadpi::ensureStartedForConfiguredStrategy, "anti-block-fgs-start");
            t.setDaemon(true);
            t.start();
        }
        return START_STICKY;
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        // Intentionally keep running when Anti-block is enabled or a strategy scan is active.
        if (!AntiBlockPrefs.isEnabled(this) && !AntiBlockSettingsHelper.isScanning()) {
            sRunning = false;
            stopSelf();
        }
        super.onTaskRemoved(rootIntent);
    }

    @Override
    public void onTimeout(int startId) {
        sRunning = false;
        stopSelf(startId);
    }

    public void onTimeout(int startId, int fgsType) {
        sRunning = false;
        stopSelf(startId);
    }

    @Override
    public void onDestroy() {
        sRunning = false;
        super.onDestroy();
    }

    private void promoteToForeground(String statusText) {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                ensureChannel(this, nm);
            }
            Notification notif = buildNotification(this, statusText);
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIF_ID, notif, FGS_TYPE_SPECIAL_USE);
            } else {
                startForeground(NOTIF_ID, notif);
            }
        } catch (Throwable ignored) {
        }
    }

    private static void ensureChannel(Context context, NotificationManager nm) {
        if (Build.VERSION.SDK_INT < 26) {
            return;
        }
        AntiBlockStrings.Pack s = AntiBlockStrings.get(context);
        NotificationChannel ch = new NotificationChannel(
                CHANNEL_ID, s.bgNotifChannelName, NotificationManager.IMPORTANCE_LOW);
        ch.setShowBadge(false);
        ch.setSound(null, null);
        ch.enableVibration(false);
        nm.createNotificationChannel(ch);
    }

    private static Notification buildNotification(Context context, String statusText) {
        AntiBlockStrings.Pack s = AntiBlockStrings.get(context);
        String body = statusText;
        if (body == null || body.isEmpty()) {
            String activeName = AntiBlockStrategies.byId(AntiBlockPrefs.getStrategyId(context)).shortName;
            body = String.format(Locale.ROOT, s.bgNotifActiveFmt, activeName);
        }

        int smallIcon = context.getResources().getIdentifier(
                "ic_mobile_top_bar_logo", "drawable", context.getPackageName());
        if (smallIcon == 0) {
            smallIcon = android.R.drawable.stat_notify_sync;
        }

        PendingIntent contentIntent = null;
        try {
            Intent launch = context.getPackageManager().getLaunchIntentForPackage(context.getPackageName());
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                int piFlags = PendingIntent.FLAG_UPDATE_CURRENT;
                if (Build.VERSION.SDK_INT >= 23) {
                    piFlags |= PendingIntent.FLAG_IMMUTABLE;
                }
                contentIntent = PendingIntent.getActivity(context, 0, launch, piFlags);
            }
        } catch (Throwable ignored) {
        }

        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(context, CHANNEL_ID)
                : new Notification.Builder(context);
        b.setSmallIcon(smallIcon)
                .setContentTitle("Tubr \u00b7 " + s.title)
                .setContentText(body)
                .setOngoing(true)
                .setOnlyAlertOnce(true);
        if (contentIntent != null) {
            b.setContentIntent(contentIntent);
        }
        return b.build();
    }
}
