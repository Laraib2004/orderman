package com.ordrino.orderman;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The restaurant's Epson printers, from restaurants/{id}:
 *
 *   fiscal_printers   [{id, name, ip}]  RT fiscal printers ("Cassa 1", "Cassa 2"): each is its own
 *                     cash register with its own receipts and daily closing. Restaurants set up
 *                     before the list only have epson_printer_ip, read as one printer "main".
 *   station_printers  {kitchen: ip, bar: ip, pizzeria: ip}  ticket printers (comande), optional
 *
 * What this phone does is kept on the phone: which fiscal printer it prints receipts on, and
 * whether it is the print hub that prints the order tickets (see PrintHub).
 */
final class Printers {

    /** One RT fiscal printer. */
    static final class Fiscal {
        final String id;
        final String name;
        final String ip;

        Fiscal(String id, String name, String ip) {
            this.id = id;
            this.name = name;
            this.ip = ip;
        }

        Map<String, Object> toMap() {
            Map<String, Object> map = new HashMap<>();
            map.put("id", id);
            map.put("name", name);
            map.put("ip", ip);
            return map;
        }
    }

    static final String LEGACY_ID = "main";
    private static final String PREFS = "printers";

    private Printers() {
    }

    static List<Fiscal> fiscalFrom(Object stored, String legacyIp) {
        List<Fiscal> printers = new ArrayList<>();
        if (stored instanceof List) {
            for (Object entry : (List<?>) stored) {
                if (!(entry instanceof Map)) continue;
                Map<?, ?> map = (Map<?, ?>) entry;
                Object id = map.get("id"), name = map.get("name"), ip = map.get("ip");
                if (id instanceof String && ip instanceof String && !((String) ip).trim().isEmpty()) {
                    printers.add(new Fiscal((String) id, name instanceof String ? (String) name : "", ((String) ip).trim()));
                }
            }
        }
        if (printers.isEmpty() && legacyIp != null && !legacyIp.trim().isEmpty()) {
            printers.add(new Fiscal(LEGACY_ID, "", legacyIp.trim()));
        }
        return printers;
    }

    static Map<String, String> stationsFrom(Object stored) {
        Map<String, String> stations = new HashMap<>();
        if (stored instanceof Map) {
            for (Map.Entry<?, ?> entry : ((Map<?, ?>) stored).entrySet()) {
                if (entry.getValue() instanceof String && !((String) entry.getValue()).trim().isEmpty()) {
                    stations.put(String.valueOf(entry.getKey()), ((String) entry.getValue()).trim());
                }
            }
        }
        return stations;
    }

    /** A printer's name for staff, e.g. "Cassa 1", or its address when it has none. */
    static String label(Fiscal printer) {
        return printer.name == null || printer.name.trim().isEmpty() ? printer.ip : printer.name.trim();
    }

    static Fiscal byId(List<Fiscal> printers, String id) {
        for (Fiscal printer : printers) if (printer.id.equals(id)) return printer;
        return null;
    }

    // ---- This phone ----

    /** This phone's fiscal printer; the only one if there is one; null if it still has to choose. */
    static Fiscal chosen(Context context, String restaurantId, List<Fiscal> printers) {
        if (printers.isEmpty()) return null;
        if (printers.size() == 1) return printers.get(0);
        return byId(printers, prefs(context).getString("fiscal_" + restaurantId, ""));
    }

    static void choose(Context context, String restaurantId, String printerId) {
        prefs(context).edit().putString("fiscal_" + restaurantId, printerId).apply();
    }

    /** Asks which fiscal printer this phone prints its receipts on, and remembers it. */
    static void ask(android.app.Activity activity, String restaurantId, List<Fiscal> printers,
                    java.util.function.Consumer<Fiscal> chosen) {
        if (activity.isFinishing() || printers.isEmpty()) return;
        String[] names = new String[printers.size()];
        for (int i = 0; i < printers.size(); i++) names[i] = label(printers.get(i));
        new com.google.android.material.dialog.MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.printer_choose_title)
                .setItems(names, (dialog, which) -> {
                    choose(activity, restaurantId, printers.get(which).id);
                    chosen.accept(printers.get(which));
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    /** This device prints the restaurant's order tickets (see PrintHub). */
    static boolean isPrintHub(Context context, String restaurantId) {
        return prefs(context).getBoolean("hub_" + restaurantId, false);
    }

    static void setPrintHub(Context context, String restaurantId, boolean hub) {
        SharedPreferences.Editor edit = prefs(context).edit().putBoolean("hub_" + restaurantId, hub);
        if (hub) {
            edit.putString("hub_restaurant", restaurantId);
        } else if (restaurantId.equals(hubRestaurant(context))) {
            edit.remove("hub_restaurant");
        }
        edit.apply();
    }

    /**
     * The restaurant this device prints tickets for, so the print hub can start again by itself
     * (after a restart of the phone or an update); null when it isn't a print hub.
     */
    static String hubRestaurant(Context context) {
        String restaurantId = prefs(context).getString("hub_restaurant", null);
        return restaurantId != null && isPrintHub(context, restaurantId) ? restaurantId : null;
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
