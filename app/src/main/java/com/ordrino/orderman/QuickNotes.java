package com.ordrino.orderman;

import android.content.Context;

import com.google.firebase.firestore.DocumentSnapshot;

import java.util.ArrayList;
import java.util.List;

/**
 * The notes waiters tap when they add a note to a dish. A restaurant can set its own in
 * "Restaurant details" (restaurants/{id}.quick_notes, e.g. the flavours of a grill: "Hot",
 * "Mango Lime"); without them it gets these defaults, in the app's language.
 */
final class QuickNotes {

    static final String FIELD = "quick_notes";

    private static final int[] DEFAULTS = {
            R.string.note_lactose, R.string.note_gluten, R.string.note_nuts,
            R.string.note_vegetarian, R.string.note_no_onion, R.string.note_well_done,
    };

    private QuickNotes() {
    }

    static List<String> defaults(Context context) {
        List<String> notes = new ArrayList<>();
        for (int id : DEFAULTS) notes.add(context.getString(id));
        return notes;
    }

    /** The restaurant's own notes, or the defaults when it has none. */
    static List<String> of(Context context, DocumentSnapshot restaurant) {
        Object stored = restaurant != null ? restaurant.get(FIELD) : null;
        if (!(stored instanceof List)) return defaults(context);
        List<String> notes = new ArrayList<>();
        for (Object note : (List<?>) stored) {
            if (note != null && !note.toString().trim().isEmpty()) notes.add(note.toString().trim());
        }
        return notes;
    }

    /** One note per line, as the manager edits them. */
    static String toText(List<String> notes) {
        return String.join("\n", notes);
    }

    static List<String> fromText(String text) {
        List<String> notes = new ArrayList<>();
        for (String line : text.split("\n")) {
            if (!line.trim().isEmpty()) notes.add(line.trim());
        }
        return notes;
    }
}
