package com.ordrino.orderman;

import com.google.firebase.firestore.FieldValue;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.HashMap;
import java.util.Map;

/**
 * One paid bill (or part of one) in restaurants/{id}/sales. It is written in the same transaction
 * that takes the items off the table, so no payment exists without its entry. The daily closing
 * counts every entry not closed yet ({@link #CLOSURE} still null) and then marks it with the
 * closing, so a payment is never left out or counted twice.
 */
final class Sale {

    // Field names in Firestore
    static final String CREATED_AT = "created_at";
    static final String TABLE = "table";
    static final String STAFF = "staff_uid";
    static final String METHOD = "method";
    static final String VIA = "via";
    static final String ITEMS_CENTS = "items_cents";
    static final String TIP_CENTS = "tip_cents";
    static final String TOTAL_CENTS = "total_cents";
    static final String RECEIPT = "receipt";
    static final String RECEIPT_CONFIRMED = "receipt_confirmed_by_printer";
    static final String EPSON_NUMBER = "epson_number";
    static final String EPSON_Z = "epson_z";
    static final String EPSON_SERIAL = "epson_serial";
    /** Which of the restaurant's fiscal printers (Printers.Fiscal.id) printed the receipt */
    static final String PRINTER = "printer_id";
    static final String CLOSURE = "closure_id";

    // How it was paid
    static final String CASH = "cash";
    static final String CARD = "card";
    /** Paid on the restaurant's own till (e.g. DISH): Ordrino doesn't know cash or card. */
    static final String ON_REGISTER = "register";

    // Where the receipt came from
    static final String RECEIPT_EPSON = "epson";
    static final String RECEIPT_ACUBE = "acube";
    static final String RECEIPT_REGISTER = "register";

    /** The entry's document id, fixed up front: saving it again after a lost answer finds it done. */
    final String id;
    private final String method;
    private final String via;
    /** What was charged for the items (without tip): the receipt's amount, not what the bill shows */
    private final double items;
    private final double tip;
    private final String receipt;
    private final boolean confirmedByPrinter;
    private final Map<String, String> printerInfo;
    private final String printerId;

    private Sale(String id, String method, String via, double items, double tip, String receipt,
                 boolean confirmedByPrinter, Map<String, String> printerInfo, String printerId) {
        this.printerId = printerId;
        this.id = id;
        this.method = method;
        this.via = via;
        this.items = items;
        this.tip = tip;
        this.receipt = receipt;
        this.confirmedByPrinter = confirmedByPrinter;
        this.printerInfo = printerInfo;
    }

    /** Receipt printed on the restaurant's Epson; {@code printerInfo} null when staff confirmed it by hand. */
    static Sale epson(String printerId, boolean card, String via, double items, double tip, Map<String, String> printerInfo) {
        return new Sale(newId(), card ? CARD : CASH, card ? via : null, items, tip, RECEIPT_EPSON,
                printerInfo != null, printerInfo, printerId);
    }

    /** Digital receipt from A-Cube. */
    static Sale acube(boolean card, String via, double items, double tip) {
        return new Sale(newId(), card ? CARD : CASH, card ? via : null, items, tip, RECEIPT_ACUBE, true, null, null);
    }

    /** Paid and receipted on the restaurant's own register. */
    static Sale onRegister(double items) {
        return new Sale(newId(), ON_REGISTER, null, items, 0, RECEIPT_REGISTER, true, null, null);
    }

    /** The items' total, as charged. */
    static double itemsTotal(java.util.List<OrderItem> items) {
        double total = 0;
        for (OrderItem item : items) total += item.getPrice() * item.getQuantity();
        return Money.round(total);
    }

    long itemsCents() {
        return Money.toCents(items);
    }

    private static String newId() {
        return java.util.UUID.randomUUID().toString().replace("-", "");
    }

    // ---- Kept on the phone while it can't be saved (see PendingPayments) ----

    JSONObject toJson() throws JSONException {
        JSONObject json = new JSONObject();
        json.put("id", id);
        json.put("method", method);
        json.put("via", via);
        json.put("items", items);
        json.put("tip", tip);
        json.put("receipt", receipt);
        json.put("confirmed", confirmedByPrinter);
        if (printerInfo != null) json.put("printer", new JSONObject(printerInfo));
        json.put("printer_id", printerId);
        return json;
    }

    static Sale fromJson(JSONObject json) throws JSONException {
        Map<String, String> printer = null;
        JSONObject stored = json.optJSONObject("printer");
        if (stored != null) {
            printer = new HashMap<>();
            for (java.util.Iterator<String> keys = stored.keys(); keys.hasNext(); ) {
                String key = keys.next();
                printer.put(key, stored.getString(key));
            }
        }
        return new Sale(json.getString("id"), json.getString("method"),
                json.isNull("via") ? null : json.optString("via", null), json.getDouble("items"), json.getDouble("tip"),
                json.getString("receipt"), json.getBoolean("confirmed"), printer,
                json.isNull("printer_id") ? null : json.optString("printer_id", null));
    }

    Map<String, Object> toMap(int tableNumber, String staffUid) {
        long itemsCents = Money.toCents(items);
        long tipCents = Money.toCents(tip);
        Map<String, Object> data = new HashMap<>();
        data.put(CREATED_AT, FieldValue.serverTimestamp());
        data.put(TABLE, tableNumber);
        data.put(STAFF, staffUid);
        data.put(METHOD, method);
        data.put(VIA, via);
        data.put(ITEMS_CENTS, itemsCents);
        data.put(TIP_CENTS, tipCents);
        data.put(TOTAL_CENTS, itemsCents + tipCents);
        data.put(RECEIPT, receipt);
        data.put(RECEIPT_CONFIRMED, confirmedByPrinter);
        if (printerInfo != null) {
            data.put(EPSON_NUMBER, printerInfo.get("fiscalReceiptNumber"));
            data.put(EPSON_Z, printerInfo.get("zRepNumber"));
            data.put(EPSON_SERIAL, printerInfo.get("serialNumber"));
        }
        if (printerId != null) data.put(PRINTER, printerId);
        data.put(CLOSURE, null);
        return data;
    }
}
