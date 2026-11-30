package com.ordrino.orderman;

// Prices are stored as doubles in Firestore, so every conversion to cents and every
// running total must be rounded, otherwise 2.30 * 100 becomes 229 and paid tables
// keep a 0.0000000001 balance.
public final class Money {

    private Money() {}

    public static int toCents(double euros) {
        return (int) Math.round(euros * 100);
    }

    public static double round(double euros) {
        return Math.round(euros * 100) / 100.0;
    }

    public static boolean isZeroOrLess(double euros) {
        return round(euros) <= 0.0;
    }

    // "€9.50" in English, "€9,50" in German and Italian (the app's language)
    public static String format(double euros) {
        return String.format(java.util.Locale.getDefault(), "€%.2f", round(euros));
    }

    // Accepts "2,50" as well as "2.50" (Italian keyboards). Throws NumberFormatException.
    public static double parse(String text) {
        return Double.parseDouble(text.trim().replace(',', '.'));
    }
}
