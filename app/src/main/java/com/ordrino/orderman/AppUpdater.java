package com.ordrino.orderman;

import android.app.Activity;
import android.app.DownloadManager;
import android.content.Context;
import android.net.Uri;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.progressindicator.LinearProgressIndicator;

import com.google.firebase.firestore.FirebaseFirestore;

public class AppUpdater {

    private static final long PROGRESS_INTERVAL_MS = 500;
    // How long "Opening the installer…" stays before Android's prompt covers it
    private static final long OPENING_MS = 3000;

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
                        if (isDownloading(latestVersion)) {
                            // Reopened during an "ask" download: show how far it got
                            if (!silent) showProgress(activity.getSharedPreferences("update_prefs", Context.MODE_PRIVATE)
                                    .getLong("download_id", -1));
                            return;
                        }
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
                    .setPositiveButton(R.string.update_button, (dialog, which) -> {
                        askForNotifications();
                        downloadApk(url, false);
                    })
                    .show();

        } catch (Exception e) {
            AppLog.e("AppUpdater",
                    "Dialog failed (activity probably destroyed)", e);
        }
    }

    /**
     * Android 13+ shows "Ordrino was updated, tap to open" (AppUpdatedReceiver) only with this
     * permission; the system asks once, the download goes on meanwhile.
     */
    private void askForNotifications() {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.TIRAMISU) return;
        if (androidx.core.content.ContextCompat.checkSelfPermission(activity, android.Manifest.permission.POST_NOTIFICATIONS)
                == android.content.pm.PackageManager.PERMISSION_GRANTED) return;
        androidx.core.app.ActivityCompat.requestPermissions(activity,
                new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 0);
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
            // No "download complete" notification: the installer opens by itself (see
            // UpdateInstaller.showPrompt), so there is no file to tap
            request.setNotificationVisibility(silent
                    ? DownloadManager.Request.VISIBILITY_HIDDEN
                    : DownloadManager.Request.VISIBILITY_VISIBLE);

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
            if (!silent) showProgress(downloadId);


        } catch (Exception e) {
            AppLog.e("AppUpdater", "Download failed", e);
        }
    }

    /**
     * Shows the download from 0 to 100 %. DownloadReceiver then hands the file to Android, whose
     * "Update?" prompt opens by itself.
     */
    private void showProgress(long downloadId) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        DownloadManager manager = (DownloadManager) activity.getSystemService(Context.DOWNLOAD_SERVICE);
        if (manager == null) return;

        View view = activity.getLayoutInflater().inflate(R.layout.dialog_update_progress, null);
        LinearProgressIndicator bar = view.findViewById(R.id.progress_update);
        TextView text = view.findViewById(R.id.text_update_progress);
        text.setText(R.string.update_downloading);
        AlertDialog dialog;
        try {
            dialog = new MaterialAlertDialogBuilder(activity)
                    .setTitle(R.string.update_download_title)
                    .setView(view)
                    .setCancelable(false)
                    .show();
        } catch (Exception e) {
            AppLog.e("AppUpdater", "Progress dialog failed (activity probably destroyed)", e);
            return;
        }

        Handler handler = new Handler(Looper.getMainLooper());
        handler.post(new Runnable() {
            @Override
            public void run() {
                if (activity.isFinishing() || activity.isDestroyed() || !dialog.isShowing()) return;
                int status = DownloadManager.STATUS_FAILED;
                long done = 0, total = 0;
                try (android.database.Cursor cursor = manager.query(
                        new DownloadManager.Query().setFilterById(downloadId))) {
                    if (cursor != null && cursor.moveToFirst()) {
                        status = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS));
                        done = cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR));
                        total = cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES));
                    }
                } catch (Exception e) {
                    AppLog.e("AppUpdater", "Could not read the download progress", e);
                }

                if (status == DownloadManager.STATUS_SUCCESSFUL) {
                    bar.setIndeterminate(false);
                    bar.setProgressCompat(100, true);
                    text.setText(R.string.update_opening);
                    handler.postDelayed(dialog::dismiss, OPENING_MS);
                    return;
                }
                if (status == DownloadManager.STATUS_FAILED) {
                    dialog.dismiss();
                    Toast.makeText(activity, R.string.update_download_failed, Toast.LENGTH_LONG).show();
                    return;
                }
                if (total > 0) {
                    int percent = (int) Math.min(100, done * 100 / total);
                    bar.setIndeterminate(false);
                    bar.setProgressCompat(percent, true);
                    text.setText(activity.getString(R.string.update_progress, percent));
                }
                handler.postDelayed(this, PROGRESS_INTERVAL_MS);
            }
        });
    }
}
