package com.ordrino.orderman;

import android.app.Activity;
import android.content.Context;
import android.content.res.Configuration;

import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.os.LocaleListCompat;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.Locale;

/**
 * The app's language: English, German or Italian, chosen on the phone ("Language" on the sign-in
 * and home screens) or, until someone picks one, the phone's own language. AppCompat remembers the
 * choice and applies it to every screen.
 *
 * Words stored in Firestore (categories, table areas, statuses) stay English, so all phones keep
 * reading the same data; {@link #label} shows them in the app's language.
 */
public final class Lang {

    /** Language tags offered, "" = follow the phone. */
    private static final String[] TAGS = {"", "en", "de", "it"};

    private static Context app;

    private Lang() {
    }

    static void init(Context context) {
        app = context.getApplicationContext();
    }

    /** Shows the language choice; the screen reloads in the new language. */
    public static void choose(Activity activity) {
        String[] names = {
                activity.getString(R.string.language_phone),
                "English", "Deutsch", "Italiano", // each in its own language, so everyone finds theirs
        };
        String current = AppCompatDelegate.getApplicationLocales().toLanguageTags();
        int checked = 0;
        for (int i = 1; i < TAGS.length; i++) {
            if (current.startsWith(TAGS[i])) checked = i;
        }
        new MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.language_title)
                .setSingleChoiceItems(names, checked, (dialog, which) -> {
                    dialog.dismiss();
                    AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(TAGS[which]));
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    /** For the backend's Accept-Language header, so its messages come in the same language. */
    public static String tag() {
        LocaleListCompat chosen = AppCompatDelegate.getApplicationLocales();
        return chosen.isEmpty() ? Locale.getDefault().toLanguageTag() : chosen.toLanguageTags();
    }

    /** Text in the app's language for code without a screen (e.g. the backend connection). */
    public static String text(int res, Object... args) {
        if (app == null) return "";
        LocaleListCompat chosen = AppCompatDelegate.getApplicationLocales();
        Context context = app;
        if (!chosen.isEmpty()) {
            Configuration config = new Configuration(app.getResources().getConfiguration());
            config.setLocale(chosen.get(0));
            context = app.createConfigurationContext(config);
        }
        return context.getString(res, args);
    }

    /**
     * A stored English word in the app's language: keysRes and labelsRes are parallel arrays.
     * Unknown words (typed by hand in older versions) are shown as they are.
     */
    public static String label(Context context, int keysRes, int labelsRes, String key) {
        if (key == null) return "";
        String[] keys = context.getResources().getStringArray(keysRes);
        String[] labels = context.getResources().getStringArray(labelsRes);
        for (int i = 0; i < keys.length && i < labels.length; i++) {
            if (keys[i].equalsIgnoreCase(key)) return labels[i];
        }
        return key;
    }
}
