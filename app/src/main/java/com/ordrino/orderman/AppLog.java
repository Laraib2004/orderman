package com.ordrino.orderman;

import android.os.Build;
import android.util.Log;

import com.google.firebase.crashlytics.FirebaseCrashlytics;
import com.stripe.stripeterminal.external.models.TerminalException;

import java.util.Arrays;

/**
 * Error log that also reaches us from the phones in the restaurants: every error is written to
 * Logcat and sent to Firebase Crashlytics (Firebase console > Crashlytics > Non-fatals), together
 * with the phone model, Android version, app version, restaurant and role. Crashes are sent too.
 */
public final class AppLog {

    private AppLog() {
    }

    /** Called once at app start. */
    static void init() {
        FirebaseCrashlytics crashlytics = FirebaseCrashlytics.getInstance();
        crashlytics.setCustomKey("build_type", BuildConfig.BUILD_TYPE);
        crashlytics.setCustomKey("simulated_card_reader", BuildConfig.SIMULATED_CARD_READER);
        crashlytics.setCustomKey("security_patch", Build.VERSION.SECURITY_PATCH);
    }

    /** Called after sign-in, so each error shows which restaurant and role it happened to. */
    static void setUser(String userId, String restaurantId, String role) {
        FirebaseCrashlytics crashlytics = FirebaseCrashlytics.getInstance();
        crashlytics.setUserId(userId);
        crashlytics.setCustomKey("restaurant_id", restaurantId);
        crashlytics.setCustomKey("role", role);
    }

    static void e(String tag, String message) {
        Log.e(tag, message);
        // No exception to send: make one, pointing at the caller rather than at this method
        Exception e = new Exception(tag + ": " + message);
        StackTraceElement[] stack = e.getStackTrace();
        if (stack.length > 1) e.setStackTrace(Arrays.copyOfRange(stack, 1, stack.length));
        send(tag, message, e);
    }

    static void e(String tag, String message, Throwable error) {
        Log.e(tag, message, error);
        send(tag, message, error != null ? error : new Exception(tag + ": " + message));
    }

    private static void send(String tag, String message, Throwable error) {
        try {
            FirebaseCrashlytics crashlytics = FirebaseCrashlytics.getInstance();
            // Stripe's reason, e.g. TAP_TO_PAY_UNSUPPORTED_DEVICE or TAP_TO_PAY_INSECURE_ENVIRONMENT
            crashlytics.setCustomKey("stripe_error_code",
                    error instanceof TerminalException ? ((TerminalException) error).getErrorCode().name() : "");
            crashlytics.log(tag + ": " + message);
            crashlytics.recordException(error);
        } catch (Exception ignored) {
            // Logging must never break the app (e.g. Firebase not started in unit tests)
        }
    }
}
