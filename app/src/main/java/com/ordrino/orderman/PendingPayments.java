package com.ordrino.orderman;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * Payments that are done (money taken, receipt issued) but not saved in Firestore yet, e.g. the
 * internet dropped right after the Epson printer printed. They stay on this phone until saving
 * works, so the items are never charged a second time and the sale reaches the daily closing.
 */
final class PendingPayments {

    private static final String PREFS = "pending_payments";

    /** One payment to save: the bill lines paid (line id -> units) and its sale entry. */
    static final class Pending {
        final String tableId;
        final Map<String, Integer> items;
        final Sale sale;

        Pending(String tableId, Map<String, Integer> items, Sale sale) {
            this.tableId = tableId;
            this.items = items;
            this.sale = sale;
        }
    }

    private PendingPayments() {
    }

    static void keep(Context context, String tableId, Map<String, Integer> items, Sale sale) {
        try {
            JSONObject json = new JSONObject();
            json.put("table", tableId);
            json.put("items", new JSONObject(items));
            json.put("sale", sale.toJson());
            prefs(context).edit().putString(sale.id, json.toString()).apply();
        } catch (JSONException e) {
            AppLog.e("PendingPayments", "Could not keep the payment", e);
        }
    }

    static void done(Context context, String saleId) {
        prefs(context).edit().remove(saleId).apply();
    }

    static List<Pending> forTable(Context context, String tableId) {
        List<Pending> pending = new ArrayList<>();
        for (Object value : prefs(context).getAll().values()) {
            try {
                JSONObject json = new JSONObject((String) value);
                if (!tableId.equals(json.getString("table"))) continue;
                Map<String, Integer> items = new HashMap<>();
                JSONObject lines = json.getJSONObject("items");
                for (Iterator<String> keys = lines.keys(); keys.hasNext(); ) {
                    String key = keys.next();
                    items.put(key, lines.getInt(key));
                }
                pending.add(new Pending(tableId, items, Sale.fromJson(json.getJSONObject("sale"))));
            } catch (JSONException | ClassCastException e) {
                AppLog.e("PendingPayments", "Unreadable pending payment", e);
            }
        }
        return pending;
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
