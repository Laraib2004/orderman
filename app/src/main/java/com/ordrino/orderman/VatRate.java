package com.ordrino.orderman;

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
            new VatRate("10", "10% – food and drinks served in the restaurant"),
            new VatRate("22", "22% – standard rate (e.g. merchandise, goods to take away)"),
            new VatRate("5", "5% – reduced rate"),
            new VatRate("4", "4% – basic foods (e.g. bread, milk to take away)")
    );

    public final String code;
    public final String label;

    private VatRate(String code, String label) {
        this.code = code;
        this.label = label;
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

    @Override
    public String toString() {
        return label; // shown by the spinner
    }
}
