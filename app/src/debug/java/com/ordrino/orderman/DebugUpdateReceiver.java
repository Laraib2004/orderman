package com.ordrino.orderman;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import java.io.File;

/**
 * Debug builds only: tests UpdateInstaller without publishing a release. Copy an APK into the
 * app's Download folder, then:
 *   adb shell am broadcast -n com.ordrino.orderman/.DebugUpdateReceiver
 *       --es apk ordrino_update.apk --ei version 101 --ez silent true
 */
public class DebugUpdateReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        File apk = new File(UpdateInstaller.downloadDir(context), intent.getStringExtra("apk"));
        int version = intent.getIntExtra("version", 0);
        boolean silent = intent.getBooleanExtra("silent", false);
        PendingResult pending = goAsync();
        new Thread(() -> {
            try {
                UpdateInstaller.stage(context, apk, version, silent);
                AppLog.e("DebugUpdateReceiver", "Staged " + version + (silent ? " (silent)" : ""));
            } catch (Exception e) {
                AppLog.e("DebugUpdateReceiver", "Staging failed", e);
            } finally {
                pending.finish();
            }
        }).start();
    }
}
