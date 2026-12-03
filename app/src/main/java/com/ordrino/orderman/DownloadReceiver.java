package com.ordrino.orderman;

import android.app.DownloadManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.security.MessageDigest;

public class DownloadReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {

        if (!DownloadManager.ACTION_DOWNLOAD_COMPLETE.equals(intent.getAction()))
            return;

        long completedId = intent.getLongExtra(
                DownloadManager.EXTRA_DOWNLOAD_ID, -1);

        long savedId = context.getSharedPreferences(
                        "update_prefs", Context.MODE_PRIVATE)
                .getLong("download_id", -1);

        if (completedId != savedId) return;

        DownloadManager manager =
                (DownloadManager) context.getSystemService(Context.DOWNLOAD_SERVICE);

        if (manager == null) return;

        PendingResult pending = goAsync();
        new Thread(() -> {
            try {
                handleDownload(context, manager, completedId);
            } finally {
                pending.finish();
            }
        }).start();
    }

    private static void handleDownload(Context context, DownloadManager manager, long downloadId) {
        DownloadManager.Query query = new DownloadManager.Query();
        query.setFilterById(downloadId);
        SharedPreferences prefs = context.getSharedPreferences("update_prefs", Context.MODE_PRIVATE);

        try (android.database.Cursor cursor = manager.query(query)) {
            if (cursor == null || !cursor.moveToFirst()) return;
            int status = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS));
            if (status != DownloadManager.STATUS_SUCCESSFUL) return;

            String uriString = cursor.getString(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_LOCAL_URI));
            File file = new File(Uri.parse(uriString).getPath());

            String expectedSha256 = prefs.getString("apk_sha256", null);
            if (expectedSha256 != null && !expectedSha256.isEmpty()
                    && !expectedSha256.equals(sha256Of(file))) {
                AppLog.e("DownloadReceiver", "Update APK checksum mismatch, not installing");
                //noinspection ResultOfMethodCallIgnored
                file.delete();
                return;
            }

            UpdateInstaller.stage(context, file, prefs.getInt("download_version", 0),
                    prefs.getBoolean("download_silent", false));
        } catch (Exception e) {
            AppLog.e("DownloadReceiver", "Install failed", e);
        }
    }

    private static String sha256Of(File file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new FileInputStream(file)) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) digest.update(buffer, 0, read);
        }
        StringBuilder hex = new StringBuilder();
        for (byte b : digest.digest()) hex.append(String.format("%02x", b));
        return hex.toString();
    }
}
