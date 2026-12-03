package com.ordrino.orderman;

import android.app.Application;

import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.firestore.FirebaseFirestore;
import com.stripe.stripeterminal.TerminalApplicationDelegate;
import com.stripe.stripeterminal.taptopay.TapToPay;

public class MyApplication extends Application {

    private static final String TAG = "MyApplication";

    @Override
    public void onCreate() {
        super.onCreate(); // Always call super.onCreate() first
        Lang.init(this);

        // Skip initialization if running in the TTPA process.
        if (TapToPay.isInTapToPayProcess()) return;

        AppLog.init();
        UpdateInstaller.watch(this);

        // Local testing against the Firebase emulators on the development computer
        // (build with -PuseFirebaseEmulator=true; always off in release builds)
        if (BuildConfig.USE_FIREBASE_EMULATOR) {
            FirebaseAuth.getInstance().useEmulator("10.0.2.2", 9099);
            FirebaseFirestore.getInstance().useEmulator("10.0.2.2", 8085);
        }

        // For example, this will be skipped.
        TerminalApplicationDelegate.onCreate(this);
    }
}
