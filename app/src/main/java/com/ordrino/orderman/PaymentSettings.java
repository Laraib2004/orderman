package com.ordrino.orderman;

import com.google.firebase.firestore.DocumentSnapshot;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * How one restaurant takes card payments and issues fiscal receipts, from restaurants/{id}:
 *
 *   receipt_mode       "acube" (digital receipt, QR code) | "epson" (own fiscal printer)
 *                      | "register" (paid on the restaurant's own till, e.g. DISH: no receipt from Ordrino)
 *   card_mode          "stripe" (Tap to Pay on the phone) | "own_terminal" (e.g. Nexi, amount typed in)
 *                      | "sumup" (SumUp Solo, amount sent to the terminal, see SumupPayment)
 *                      | "nexi_ecr" (Nexi terminal on the restaurant's network, see NexiPayment)
 *   epson_printer_ip   e.g. "192.168.1.50": the first fiscal printer, kept for older app versions
 *   fiscal_printers, station_printers   see Printers
 *   epson_departments  {"22": "1", "10": "2", "4": "3", "5": "4", "tip": "5"}
 *   nexi_terminal_ip, nexi_terminal_port, nexi_terminal_id (optional)   for "nexi_ecr"
 */
public final class PaymentSettings {

    public static final String RECEIPTS_ACUBE = "acube";
    public static final String RECEIPTS_EPSON = "epson";
    public static final String RECEIPTS_REGISTER = "register";
    public static final String CARD_STRIPE = "stripe";
    public static final String CARD_OWN_TERMINAL = "own_terminal";
    public static final String CARD_SUMUP = "sumup";
    public static final String CARD_NEXI = "nexi_ecr";

    public final String receiptMode;
    public final String cardMode;
    public final String printerIp;
    public final Map<String, String> departments;
    public final String nexiIp;
    public final int nexiPort;
    public final String nexiTerminalId;
    /** RT fiscal printers; the first one is printerIp */
    public final List<Printers.Fiscal> fiscalPrinters;
    /** Ticket printer address by station */
    public final Map<String, String> stationPrinters;

    private PaymentSettings(String receiptMode, String cardMode, List<Printers.Fiscal> fiscalPrinters,
                            Map<String, String> stationPrinters, Map<String, String> departments,
                            String nexiIp, int nexiPort, String nexiTerminalId) {
        this.receiptMode = receiptMode;
        this.cardMode = cardMode;
        this.fiscalPrinters = fiscalPrinters;
        this.printerIp = fiscalPrinters.isEmpty() ? null : fiscalPrinters.get(0).ip;
        this.stationPrinters = stationPrinters;
        this.departments = departments;
        this.nexiIp = nexiIp;
        this.nexiPort = nexiPort;
        this.nexiTerminalId = nexiTerminalId;
    }

    /** Restaurants set up before these settings existed use A-Cube and Stripe. */
    public static PaymentSettings defaults() {
        return new PaymentSettings(RECEIPTS_ACUBE, CARD_STRIPE, new ArrayList<>(), new HashMap<>(), new HashMap<>(),
                null, 0, null);
    }

    public static PaymentSettings from(DocumentSnapshot restaurant) {
        if (restaurant == null || !restaurant.exists()) return defaults();
        String stored = restaurant.getString("receipt_mode");
        String receipts = RECEIPTS_EPSON.equals(stored) || RECEIPTS_REGISTER.equals(stored) ? stored : RECEIPTS_ACUBE;
        String storedCard = restaurant.getString("card_mode");
        String card = CARD_OWN_TERMINAL.equals(storedCard) || CARD_SUMUP.equals(storedCard) || CARD_NEXI.equals(storedCard)
                ? storedCard : CARD_STRIPE;
        Map<String, String> departments = new HashMap<>();
        Object storedDepartments = restaurant.get("epson_departments");
        if (storedDepartments instanceof Map) {
            for (Map.Entry<?, ?> entry : ((Map<?, ?>) storedDepartments).entrySet()) {
                if (entry.getValue() != null) departments.put(String.valueOf(entry.getKey()), String.valueOf(entry.getValue()));
            }
        }
        int nexiPort;
        try {
            nexiPort = Integer.parseInt(String.valueOf(restaurant.getString("nexi_terminal_port")).trim());
        } catch (NumberFormatException e) {
            nexiPort = 0;
        }
        return new PaymentSettings(receipts, card,
                Printers.fiscalFrom(restaurant.get("fiscal_printers"), restaurant.getString("epson_printer_ip")),
                Printers.stationsFrom(restaurant.get("station_printers")), departments,
                restaurant.getString("nexi_terminal_ip"), nexiPort, restaurant.getString("nexi_terminal_id"));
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

    public boolean usesNexi() {
        return CARD_NEXI.equals(cardMode);
    }
}
