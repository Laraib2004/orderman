package com.ordrino.orderman;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import com.google.firebase.auth.FirebaseAuth;

/**
 * Starts the print hub again by itself after the device restarts or Ordrino is updated, so the
 * counter tablet keeps printing order tickets without anyone opening Ordrino.
 */
public class PrintHubStarter extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent.getAction();
        if (!Intent.ACTION_BOOT_COMPLETED.equals(action) && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) return;
        if (Printers.hubRestaurant(context) == null || FirebaseAuth.getInstance().getCurrentUser() == null) return;
        PrintHubService.start(context);
    }
}
