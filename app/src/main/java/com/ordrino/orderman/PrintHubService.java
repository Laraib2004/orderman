package com.ordrino.orderman;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.app.ServiceCompat;
import androidx.core.content.ContextCompat;

import com.google.firebase.auth.FirebaseAuth;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Keeps the print hub (PrintHub) running on its device while the screen is off or another app
 * is open, as a foreground service with a permanent notification ("Printing order tickets").
 * It starts again by itself after the device restarts or Ordrino is updated (PrintHubStarter).
 *
 * When a ticket printer stops (out of paper, cover open, switched off), a separate alert with
 * sound says which one and what to do; it goes away by itself once that printer prints again.
 * A printer whose paper is nearly finished gets a quieter reminder.
 */
public class PrintHubService extends Service {

    private static final String CHANNEL_RUNNING = "print_hub";
    private static final String CHANNEL_ALERTS = "printer_alerts";
    private static final int NOTIFICATION_RUNNING = 7101;
    private static final int NOTIFICATION_ALERT_BASE = 7110;

    private PowerManager.WakeLock wakeLock;
    private WifiManager.WifiLock wifiLock;
    private final Runnable refresh = this::refresh;
    // Stations already alerted, so the sound plays once per problem and not on every retry
    private final Set<String> alerted = new HashSet<>();
    private final Set<String> warnedLow = new HashSet<>();

    /**
     * Starts or stops the service for this device's setting: it runs when this device is the
     * print hub of {@code restaurantId} and a station has a ticket printer. Call while Ordrino is
     * on screen (Android lets apps start a foreground service only then).
     */
    static void sync(Context context, String restaurantId, boolean stationsHavePrinters) {
        if (restaurantId != null && stationsHavePrinters && Printers.isPrintHub(context, restaurantId)) {
            start(context);
        } else {
            stop(context);
        }
    }

    static void start(Context context) {
        try {
            ContextCompat.startForegroundService(context, new Intent(context, PrintHubService.class));
        } catch (RuntimeException e) {
            // Android 12+ refuses when Ordrino isn't in the foreground; it starts next time it is
            AppLog.e("PrintHubService", "Could not start the print hub", e);
        }
    }

    static void stop(Context context) {
        context.stopService(new Intent(context, PrintHubService.class));
    }

    @Override
    public void onCreate() {
        super.onCreate();
        createChannels(this);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        // Android requires the notification right away, also when it then stops at once
        goForeground();
        String restaurantId = Printers.hubRestaurant(this);
        if (restaurantId == null || FirebaseAuth.getInstance().getCurrentUser() == null) {
            stopSelf();
            return START_NOT_STICKY;
        }
        holdLocks();
        PrintHub.watch(refresh);
        PrintHub.start(this, restaurantId);
        refresh();
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        PrintHub.unwatch(refresh);
        PrintHub.stop();
        NotificationManagerCompat notifications = NotificationManagerCompat.from(this);
        for (String station : Station.ALL) notifications.cancel(alertId(station));
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        if (wifiLock != null && wifiLock.isHeld()) wifiLock.release();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void goForeground() {
        int type = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                ? ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE : 0;
        ServiceCompat.startForeground(this, NOTIFICATION_RUNNING, running(getString(R.string.print_hub_all_ok)), type);
    }

    // The screen may be off for hours: keep the CPU and Wi-Fi awake so tickets come out at once.
    // The hub is meant to stay plugged in (see print_hub_start_message).
    @SuppressWarnings("deprecation")
    private void holdLocks() {
        if (wakeLock == null) {
            wakeLock = getSystemService(PowerManager.class)
                    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Ordrino:PrintHub");
            wakeLock.setReferenceCounted(false);
            wakeLock.acquire();
        }
        if (wifiLock == null) {
            WifiManager wifi = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wifi != null) {
                wifiLock = wifi.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "Ordrino:PrintHub");
                wifiLock.setReferenceCounted(false);
                wifiLock.acquire();
            }
        }
    }

    private void refresh() {
        if (PrintHub.hasNoPrinters()) {
            // No notification and no wake lock for nothing; it starts again when printers are added
            stopSelf();
            return;
        }
        List<PrintHub.StationStatus> stations = PrintHub.status();
        StringBuilder text = new StringBuilder();
        for (PrintHub.StationStatus station : stations) {
            if (station.problem == null) continue;
            if (text.length() > 0) text.append('\n');
            text.append(getString(R.string.print_hub_problem_line, getString(Station.label(station.station)), station.problem));
        }
        NotificationManagerCompat notifications = NotificationManagerCompat.from(this);
        try {
            notifications.notify(NOTIFICATION_RUNNING,
                    running(text.length() > 0 ? text.toString() : getString(R.string.print_hub_all_ok)));
        } catch (SecurityException e) {
            // Notifications not allowed: the service runs anyway, only without the text
        }
        for (PrintHub.StationStatus station : stations) alert(notifications, station);
    }

    private void alert(NotificationManagerCompat notifications, PrintHub.StationStatus station) {
        String name = getString(Station.label(station.station));
        String title;
        String text;
        if (station.problem != null) {
            title = getString(station.paperOut ? R.string.printer_alert_paper_out_title : R.string.printer_alert_problem_title, name);
            text = station.paperOut
                    ? getString(R.string.printer_alert_paper_out_text, station.waiting)
                    : getString(R.string.printer_alert_problem_text, station.problem, station.waiting);
            warnedLow.remove(station.station);
        } else if (station.paperLow) {
            title = getString(R.string.printer_alert_paper_low_title, name);
            text = getString(R.string.printer_alert_paper_low_text);
            alerted.remove(station.station);
        } else {
            // Printing again
            alerted.remove(station.station);
            warnedLow.remove(station.station);
            notifications.cancel(alertId(station.station));
            return;
        }
        // Sound once per problem; later updates (e.g. the number of waiting tickets) are silent
        Set<String> seen = station.problem != null ? alerted : warnedLow;
        boolean first = seen.add(station.station);
        Notification notification = new NotificationCompat.Builder(this, CHANNEL_ALERTS)
                .setSmallIcon(R.drawable.ic_kitchen)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(text))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_ERROR)
                .setOnlyAlertOnce(!first)
                .setOngoing(station.problem != null)
                .setContentIntent(openApp())
                .build();
        try {
            if (first) notifications.cancel(alertId(station.station)); // so it sounds again
            notifications.notify(alertId(station.station), notification);
        } catch (SecurityException e) {
            AppLog.e("PrintHubService", "Notifications not allowed", e);
        }
    }

    private Notification running(String text) {
        return new NotificationCompat.Builder(this, CHANNEL_RUNNING)
                .setSmallIcon(R.drawable.ic_kitchen)
                .setContentTitle(getString(R.string.print_hub_running))
                .setContentText(text)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(text))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setContentIntent(openApp())
                .build();
    }

    private PendingIntent openApp() {
        Intent open = getPackageManager().getLaunchIntentForPackage(getPackageName());
        return PendingIntent.getActivity(this, 0, open != null ? open : new Intent(),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private static int alertId(String station) {
        int index = java.util.Arrays.asList(Station.ALL).indexOf(station);
        return NOTIFICATION_ALERT_BASE + (index >= 0 ? index : 9);
    }

    private static void createChannels(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(CHANNEL_RUNNING,
                context.getString(R.string.print_hub_channel), NotificationManager.IMPORTANCE_LOW));
        manager.createNotificationChannel(new NotificationChannel(CHANNEL_ALERTS,
                context.getString(R.string.printer_alert_channel), NotificationManager.IMPORTANCE_HIGH));
    }
}
