package com.ordrino.orderman;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;

/**
 * Installing an update closes Ordrino and leaves staff on the phone's home screen. Android doesn't
 * let Ordrino open itself again from there, so a notification says it was updated; tapping it
 * opens Ordrino (staff are still signed in). Android 13+ shows it only if notifications are allowed.
 */
public class AppUpdatedReceiver extends BroadcastReceiver {

    static final int NOTIFICATION_ID = 7001;
    private static final String CHANNEL = "updates";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (!Intent.ACTION_MY_PACKAGE_REPLACED.equals(intent.getAction())) return;
        NotificationManagerCompat notifications = NotificationManagerCompat.from(context);
        if (!notifications.areNotificationsEnabled()) return;
        Intent open = context.getPackageManager().getLaunchIntentForPackage(context.getPackageName());
        if (open == null) return;

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(CHANNEL,
                    context.getString(R.string.update_channel), NotificationManager.IMPORTANCE_HIGH);
            context.getSystemService(NotificationManager.class).createNotificationChannel(channel);
        }
        PendingIntent tap = PendingIntent.getActivity(context, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        try {
            notifications.notify(NOTIFICATION_ID, new NotificationCompat.Builder(context, CHANNEL)
                    .setSmallIcon(R.drawable.ic_restaurant_menu)
                    .setContentTitle(context.getString(R.string.update_done_title))
                    .setContentText(context.getString(R.string.update_done_text))
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setContentIntent(tap)
                    .setAutoCancel(true)
                    .build());
        } catch (SecurityException e) {
            AppLog.e("AppUpdatedReceiver", "Notifications not allowed", e);
        }
    }
}
