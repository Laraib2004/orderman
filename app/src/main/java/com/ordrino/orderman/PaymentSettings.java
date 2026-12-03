package com.ordrino.orderman;

import com.google.firebase.firestore.DocumentSnapshot;

import java.util.HashMap;
import java.util.Map;

/**
 * How one restaurant takes card payments and issues fiscal receipts, from restaurants/{id}:
 *
 *   receipt_mode       "acube" (digital receipt, QR code) | "epson" (own fiscal printer)
 *                      | "register" (paid on the restaurant's own till, e.g. DISH: no receipt from Ordrino)
 *   card_mode          "stripe" (Tap to Pay on the phone) | "own_terminal" (e.g. Nexi, amount typed in)
 *                      | "sumup" (SumUp Solo, amount sent to the terminal, see SumupPayment)
 *   epson_printer_ip   e.g. "192.168.1.50"
 *   epson_departments  {"22": "1", "10": "2", "4": "3", "5": "4", "tip": "5"}
 */
public final class PaymentSettings {

    public static final String RECEIPTS_ACUBE = "acube";
    public static final String RECEIPTS_EPSON = "epson";
    public static final String RECEIPTS_REGISTER = "register";
    public static final String CARD_STRIPE = "stripe";
    public static final String CARD_OWN_TERMINAL = "own_terminal";
    public static final String CARD_SUMUP = "sumup";

    public final String receiptMode;
    public final String cardMode;
    public final String printerIp;
    public final Map<String, String> departments;

    private PaymentSettings(String receiptMode, String cardMode, String printerIp, Map<String, String> departments) {
        this.receiptMode = receiptMode;
        this.cardMode = cardMode;
        this.printerIp = printerIp;
        this.departments = departments;
    }

    /** Restaurants set up before these settings existed use A-Cube and Stripe. */
    public static PaymentSettings defaults() {
        return new PaymentSettings(RECEIPTS_ACUBE, CARD_STRIPE, null, new HashMap<>());
    }

    public static PaymentSettings from(DocumentSnapshot restaurant) {
        if (restaurant == null || !restaurant.exists()) return defaults();
        String stored = restaurant.getString("receipt_mode");
        String receipts = RECEIPTS_EPSON.equals(stored) || RECEIPTS_REGISTER.equals(stored) ? stored : RECEIPTS_ACUBE;
        String storedCard = restaurant.getString("card_mode");
        String card = CARD_OWN_TERMINAL.equals(storedCard) || CARD_SUMUP.equals(storedCard) ? storedCard : CARD_STRIPE;
        Map<String, String> departments = new HashMap<>();
        Object storedDepartments = restaurant.get("epson_departments");
        if (storedDepartments instanceof Map) {
            for (Map.Entry<?, ?> entry : ((Map<?, ?>) storedDepartments).entrySet()) {
                if (entry.getValue() != null) departments.put(String.valueOf(entry.getKey()), String.valueOf(entry.getValue()));
            }
        }
        return new PaymentSettings(receipts, card, restaurant.getString("epson_printer_ip"), departments);
    }

    public boolean printsOnEpson() {
        return RECEIPTS_EPSON.equals(receiptMode);
    }

    /** Bills are paid on the restaurant's own till: Ordrino only takes the items off the bill. */
    public boolean paidOnOwnRegister() {
        return RECEIPTS_REGISTER.equals(receiptMode);
    }

    public boolean usesOwnCardTerminal() {
        return CARD_OWN_TERMINAL.equals(cardMode);
    }

    public boolean usesSumup() {
        return CARD_SUMUP.equals(cardMode);
    }
}
