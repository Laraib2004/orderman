package com.ordrino.orderman;

import android.app.Activity;
import android.app.Application;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageInstaller;
import android.os.Build;
import android.os.Bundle;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Arrays;
import java.util.List;

/**
 * Installs downloaded updates through Android's PackageInstaller.
 *
 * "Ask" updates are committed right away and Android shows its "Update?" prompt. "Silent" updates
 * (Android 12+, and only once Ordrino installed the version that is on the phone) are copied into
 * the installer in advance and committed when the screen turns off on a screen where nothing can
 * get lost: installing closes the app for a few seconds, which must never happen in the middle of
 * an order or a card payment. Staff open Ordrino again and are still signed in.
 */
public final class UpdateInstaller {

    private static final String PREFS = "update_prefs";
    private static final String STAGED_SESSION = "staged_session";
    private static final String STAGED_VERSION = "staged_version";

    // Screens without unsaved input: home, sign-in and the kitchen/bar list (tickets live in Firestore)
    private static final List<Class<?>> QUIET_SCREENS =
            Arrays.asList(HomeActivity.class, LoginActivity.class, OrderQueueActivity.class);

    // Last screen the user saw; null until one was shown
    private static Class<?> lastScreen;
    // Ordrino is on screen (Android only lets it open the "Update?" prompt then)
    private static boolean onScreen;
    // "Update?" prompt that came while Ordrino was in the background, shown when it comes back
    private static Intent waitingPrompt;

    private UpdateInstaller() {
    }

    /** True when Android lets Ordrino install its next version without asking. */
    static boolean canUpdateSilently(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false;
        if (!context.getPackageManager().canRequestPackageInstalls()) return false;
        try {
            // Only the app that installed the current version may update it unattended
            String installer = context.getPackageManager()
                    .getInstallSourceInfo(context.getPackageName()).getInstallingPackageName();
            return context.getPackageName().equals(installer);
        } catch (Exception e) {
            return false;
        }
    }

    /** True when this version is already copied into the installer, waiting for a quiet moment. */
    static boolean isStaged(Context context, int versionCode) {
        SharedPreferences prefs = prefs(context);
        return prefs.getInt(STAGED_VERSION, 0) == versionCode && sessionExists(context, prefs.getInt(STAGED_SESSION, -1));
    }

    /**
     * Copies the APK into a new install session. Silent updates wait for {@link #installIfQuiet};
     * the others are installed right away. Runs on a background thread (the copy takes a moment).
     */
    static void stage(Context context, File apk, int versionCode, boolean silent) throws Exception {
        abandonOwnSessions(context);
        PackageInstaller installer = context.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params =
                new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(context.getPackageName());
        params.setSize(apk.length());
        if (silent && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
        }
        int sessionId = installer.createSession(params);
        try (PackageInstaller.Session session = installer.openSession(sessionId);
             InputStream in = new FileInputStream(apk);
             OutputStream out = session.openWrite("ordrino.apk", 0, apk.length())) {
            byte[] buffer = new byte[64 * 1024];
            int read;
            while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
            session.fsync(out);
        } catch (Exception e) {
            installer.abandonSession(sessionId);
            throw e;
        }
        // The installer keeps its own copy
        //noinspection ResultOfMethodCallIgnored
        apk.delete();
        prefs(context).edit().putInt(STAGED_SESSION, sessionId).putInt(STAGED_VERSION, versionCode).apply();
        if (!silent) commit(context, sessionId);
    }

    /** Installs a waiting silent update if nobody can be interrupted right now. */
    static void installIfQuiet(Context context) {
        if (lastScreen != null && !QUIET_SCREENS.contains(lastScreen)) return;
        SharedPreferences prefs = prefs(context);
        int sessionId = prefs.getInt(STAGED_SESSION, -1);
        if (prefs.getInt(STAGED_VERSION, 0) <= BuildConfig.VERSION_CODE || !sessionExists(context, sessionId)) return;
        try {
            commit(context, sessionId);
        } catch (Exception e) {
            AppLog.e("UpdateInstaller", "Silent update failed", e);
        }
    }

    /** Removes waiting installs and downloaded files once they are no longer needed. */
    static void cleanUp(Context context) {
        abandonOwnSessions(context);
        prefs(context).edit().remove(STAGED_SESSION).remove(STAGED_VERSION).apply();
        File[] files = downloadDir(context).listFiles((dir, name) -> name.startsWith("ordrino_update"));
        if (files != null) {
            //noinspection ResultOfMethodCallIgnored
            for (File file : files) file.delete();
        }
    }

    /** Where AppUpdater downloads the APK. */
    static File downloadDir(Context context) {
        File dir = context.getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS);
        return dir != null ? dir : context.getFilesDir();
    }

    /**
     * Opens Android's "Update?" prompt. Android blocks it while Ordrino is in the background (e.g.
     * staff switched apps during the download); it then opens when Ordrino is back on screen.
     */
    static void showPrompt(Context context, Intent confirm) {
        confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (!onScreen) {
            waitingPrompt = confirm;
            return;
        }
        try {
            context.startActivity(confirm);
        } catch (Exception e) {
            AppLog.e("UpdateInstaller", "Could not show the update prompt", e);
            waitingPrompt = confirm;
        }
    }

    /** Called once from the Application: remembers the visible screen and listens for "screen off". */
    static void watch(Application app) {
        // A waiting update for this or an older version is left over from before the last update
        if (prefs(app).getInt(STAGED_VERSION, Integer.MAX_VALUE) <= BuildConfig.VERSION_CODE) cleanUp(app);

        app.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            @Override
            public void onActivityResumed(@NonNull Activity activity) {
                lastScreen = activity.getClass();
                onScreen = true;
                if (waitingPrompt != null) {
                    Intent prompt = waitingPrompt;
                    waitingPrompt = null;
                    try {
                        activity.startActivity(prompt);
                    } catch (Exception e) {
                        AppLog.e("UpdateInstaller", "Could not show the update prompt", e);
                    }
                }
            }

            @Override
            public void onActivityCreated(@NonNull Activity activity, @Nullable Bundle state) {
            }

            @Override
            public void onActivityStarted(@NonNull Activity activity) {
            }

            @Override
            public void onActivityPaused(@NonNull Activity activity) {
                onScreen = false;
            }

            @Override
            public void onActivityStopped(@NonNull Activity activity) {
            }

            @Override
            public void onActivitySaveInstanceState(@NonNull Activity activity, @NonNull Bundle state) {
            }

            @Override
            public void onActivityDestroyed(@NonNull Activity activity) {
            }
        });
        ContextCompat.registerReceiver(app, new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                installIfQuiet(context);
            }
        }, new IntentFilter(Intent.ACTION_SCREEN_OFF), ContextCompat.RECEIVER_NOT_EXPORTED);
    }

    private static void commit(Context context, int sessionId) throws Exception {
        Intent result = new Intent(context, InstallResultReceiver.class);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT
                | (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ? PendingIntent.FLAG_MUTABLE : 0);
        PendingIntent pending = PendingIntent.getBroadcast(context, sessionId, result, flags);
        try (PackageInstaller.Session session = context.getPackageManager().getPackageInstaller().openSession(sessionId)) {
            session.commit(pending.getIntentSender());
        }
    }

    private static boolean sessionExists(Context context, int sessionId) {
        return sessionId >= 0 && context.getPackageManager().getPackageInstaller().getSessionInfo(sessionId) != null;
    }

    private static void abandonOwnSessions(Context context) {
        PackageInstaller installer = context.getPackageManager().getPackageInstaller();
        for (PackageInstaller.SessionInfo info : installer.getMySessions()) {
            try {
                installer.abandonSession(info.getSessionId());
            } catch (Exception ignored) {
                // already finished
            }
        }
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
