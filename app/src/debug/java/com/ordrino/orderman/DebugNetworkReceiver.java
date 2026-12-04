package com.ordrino.orderman;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import com.google.firebase.firestore.FirebaseFirestore;

/**
 * Debug builds only: cuts Ordrino off from Firestore while the restaurant's Wi-Fi (printer,
 * terminal) keeps working, to test payments that are done but can't be saved:
 *   adb shell am broadcast -n com.ordrino.orderman/.DebugNetworkReceiver --ez online false
 */
public class DebugNetworkReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        boolean online = intent.getBooleanExtra("online", true);
        FirebaseFirestore db = FirebaseFirestore.getInstance();
        (online ? db.enableNetwork() : db.disableNetwork())
                .addOnCompleteListener(t -> AppLog.e("DebugNetworkReceiver", "Firestore " + (online ? "online" : "offline")));
    }
}
