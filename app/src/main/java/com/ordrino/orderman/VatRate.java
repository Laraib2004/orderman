package com.ordrino.orderman;

import android.content.Context;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Italian VAT (IVA) rates a manager can pick for a menu item. The code is what the fiscal
 * receipt service (A-Cube) expects; the label explains in plain words when to use it.
 * VAT is set by hand here, so no paid Stripe Tax subscription is needed.
 */
public final class VatRate {

    public static final String DEFAULT_CODE = "10";

    public static final List<VatRate> ALL = Arrays.asList(
            new VatRate("10", R.string.vat_10),
            new VatRate("22", R.string.vat_22),
            new VatRate("5", R.string.vat_5),
            new VatRate("4", R.string.vat_4)
    );

    public final String code;
    public final int label;

    private VatRate(String code, int label) {
        this.code = code;
        this.label = label;
    }

    /** The labels of {@link #ALL}, in the app's language, for a spinner. */
    public static List<String> labels(Context context) {
        List<String> labels = new ArrayList<>();
        for (VatRate rate : ALL) labels.add(context.getString(rate.label));
        return labels;
    }

    /** Index in {@link #ALL} for a stored code; unknown or missing codes fall back to 10%. */
    public static int indexOf(String code) {
        String wanted = normalize(code);
        for (int i = 0; i < ALL.size(); i++) {
            if (ALL.get(i).code.equals(wanted)) return i;
        }
        return indexOf(DEFAULT_CODE);
    }

    /** "10.0", "10 %" and "10" are the same rate. */
    static String normalize(String code) {
        if (code == null) return DEFAULT_CODE;
        String raw = code.replace("%", "").replace(',', '.').trim();
        try {
            double value = Double.parseDouble(raw);
            if (value == Math.rint(value)) return String.valueOf((long) value);
            return String.valueOf(value);
        } catch (NumberFormatException e) {
            return DEFAULT_CODE;
        }
    }
}
