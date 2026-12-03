package com.ordrino.orderman;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;

/** Android's answer to an update started by UpdateInstaller. */
public class InstallResultReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            // Android wants the user to confirm: show its "Update?" prompt
            Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
            if (confirm != null) {
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                try {
                    context.startActivity(confirm);
                } catch (Exception e) {
                    AppLog.e("InstallResultReceiver", "Could not show the update prompt", e);
                }
            }
        } else if (status != PackageInstaller.STATUS_SUCCESS) {
            // Cancelled or failed: the next update check downloads it again
            AppLog.e("InstallResultReceiver", "Update not installed: " + status + " "
                    + intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE));
            UpdateInstaller.cleanUp(context);
        }
    }
}
