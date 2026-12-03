package com.ordrino.orderman;

import android.app.Activity;
import android.app.DownloadManager;
import android.content.Context;
import android.net.Uri;
import android.os.Environment;
import android.util.Log;

import androidx.appcompat.app.AlertDialog;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import com.google.firebase.firestore.FirebaseFirestore;

public class AppUpdater {

    private final Activity activity;
    private final FirebaseFirestore db;

    public AppUpdater(Activity activity) {
        this.activity = activity;
        this.db = FirebaseFirestore.getInstance();
    }

    public void checkForUpdate() {

        int currentVersionCode = BuildConfig.VERSION_CODE;

        db.collection("config")
                .document("app_update")
                .get()
                .addOnSuccessListener(document -> {

                    if (activity == null ||
                            activity.isFinishing() ||
                            activity.isDestroyed()) {
                        Log.d("AppUpdater", "Activity dead, skipping update check.");
                        return;
                    }

                    if (!document.exists()) return;

                    Double latestVersionDouble =
                            document.getDouble("version_code");

                    if (latestVersionDouble == null) return;

                    int latestVersion = latestVersionDouble.intValue();
                    String downloadUrl = document.getString("apk_url");

                    if (latestVersion > currentVersionCode &&
                            downloadUrl != null &&
                            downloadUrl.startsWith("https://")) {
                        // Small updates are marked "silent" when they are published: installed
                        // by themselves at a quiet moment, where Android allows it
                        boolean silent = Boolean.TRUE.equals(document.getBoolean("silent"))
                                && UpdateInstaller.canUpdateSilently(activity);
                        if (UpdateInstaller.isStaged(activity, latestVersion)) {
                            // Already waiting for a quiet moment
                            if (silent) return;
                            UpdateInstaller.cleanUp(activity);
                        }
                        if (isDownloading(latestVersion)) return;
                        // Optional checksum of the APK; DownloadReceiver refuses to install a
                        // file that doesn't match it
                        String sha256 = document.getString("apk_sha256");
                        activity.getSharedPreferences("update_prefs", Context.MODE_PRIVATE)
                                .edit()
                                .putString("apk_sha256", sha256 != null ? sha256.trim().toLowerCase() : null)
                                .putInt("download_version", latestVersion)
                                .putBoolean("download_silent", silent)
                                .apply();
                        if (silent) downloadApk(downloadUrl, true);
                        else showUpdateDialog(downloadUrl);
                    } else if (latestVersion <= currentVersionCode) {
                        // Up to date: nothing left to install
                        UpdateInstaller.cleanUp(activity);
                    }

                })
                .addOnFailureListener(e ->
                        AppLog.e("AppUpdater",
                                "Update check failed", e));
    }

    private void showUpdateDialog(String url) {

        if (activity.isFinishing() || activity.isDestroyed()) return;

        try {
            new MaterialAlertDialogBuilder(activity)
                    .setTitle(R.string.update_title)
                    .setMessage(R.string.update_message)
                    .setCancelable(false)
                    .setPositiveButton(R.string.update_button,
                            (dialog, which) -> downloadApk(url, false))
                    .show();

        } catch (Exception e) {
            AppLog.e("AppUpdater",
                    "Dialog failed (activity probably destroyed)", e);
        }
    }

    /** True while this version is still being downloaded (e.g. the app was reopened meanwhile). */
    private boolean isDownloading(int versionCode) {
        android.content.SharedPreferences prefs =
                activity.getSharedPreferences("update_prefs", Context.MODE_PRIVATE);
        DownloadManager manager = (DownloadManager) activity.getSystemService(Context.DOWNLOAD_SERVICE);
        if (manager == null || prefs.getInt("download_version", 0) != versionCode) return false;
        try (android.database.Cursor cursor = manager.query(
                new DownloadManager.Query().setFilterById(prefs.getLong("download_id", -1)))) {
            if (cursor == null || !cursor.moveToFirst()) return false;
            int status = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS));
            return status == DownloadManager.STATUS_RUNNING || status == DownloadManager.STATUS_PENDING
                    || status == DownloadManager.STATUS_PAUSED;
        } catch (Exception e) {
            return false;
        }
    }

    private void downloadApk(String url, boolean silent) {

        try {
            // Earlier downloads would otherwise pile up as ordrino_update-1.apk, -2...
            UpdateInstaller.cleanUp(activity);

            DownloadManager.Request request =
                    new DownloadManager.Request(Uri.parse(url));

            request.setTitle(activity.getString(R.string.update_download_title));
            request.setDescription(activity.getString(R.string.update_downloading));
            request.setNotificationVisibility(silent
                    ? DownloadManager.Request.VISIBILITY_HIDDEN
                    : DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);

            // Scoped-storage safe destination
            request.setDestinationInExternalFilesDir(
                    activity,
                    Environment.DIRECTORY_DOWNLOADS,
                    "ordrino_update.apk"
            );

            request.setAllowedOverMetered(true);
            request.setAllowedOverRoaming(true);

            DownloadManager manager =
                    (DownloadManager) activity.getSystemService(Context.DOWNLOAD_SERVICE);

            if (manager == null) {
                AppLog.e("AppUpdater", "DownloadManager is null");
                return;
            }

            long downloadId = manager.enqueue(request);
            Log.d("AppUpdater", "Download started. ID: " + downloadId);

            // Save download ID for BroadcastReceiver
            activity.getSharedPreferences("update_prefs",
                            Context.MODE_PRIVATE)
                    .edit()
                    .putLong("download_id", downloadId)
                    .apply();


        } catch (Exception e) {
            AppLog.e("AppUpdater", "Download failed", e);
        }
    }
}
