package com.ordrino.orderman;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.List;
import java.util.UUID;

/**
 * One-time code of a payment ("operation id"). The backend remembers what each code already did,
 * so paying again after a lost answer never charges a card or issues a fiscal receipt twice.
 *
 * The code is kept on the phone per payment (same table, same items, same amounts, same method)
 * until the payment is settled, so tapping Cash / Card again reuses it - even after a restart.
 */
public final class PaymentOperation {

    private static final String PREFS = "payment_operations";
    private static final long MAX_AGE_MS = 2 * 60 * 60 * 1000; // Stripe keeps idempotency keys 24h

    private PaymentOperation() {
    }

    /** Describes exactly what is being paid; equal descriptions share one operation id. */
    public static String fingerprint(String tableId, List<OrderItem> items, double subTotal, double tip, String method) {
        StringBuilder key = new StringBuilder(tableId).append('|').append(method)
                .append('|').append(Money.toCents(subTotal)).append('|').append(Money.toCents(tip));
        java.util.List<String> lines = new java.util.ArrayList<>();
        for (OrderItem item : items) lines.add(item.getId() + "x" + item.getQuantity());
        java.util.Collections.sort(lines);
        for (String line : lines) key.append('|').append(line);
        return key.toString();
    }

    /** The operation id for this payment: the one still open from an earlier try, or a new one. */
    public static String idFor(Context context, String fingerprint) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String stored = prefs.getString(fingerprint, null);
        if (stored != null) {
            String[] parts = stored.split("@");
            if (parts.length == 2 && System.currentTimeMillis() - Long.parseLong(parts[1]) < MAX_AGE_MS) {
                return parts[0];
            }
        }
        String id = UUID.randomUUID().toString();
        prefs.edit().putString(fingerprint, id + "@" + System.currentTimeMillis()).apply();
        return id;
    }

    /** The payment is settled: the next payment of the same items gets a new id. */
    public static void settled(Context context, String fingerprint) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(fingerprint).apply();
    }
}
