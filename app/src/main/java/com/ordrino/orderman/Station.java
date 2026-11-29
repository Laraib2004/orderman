package com.ordrino.orderman;

/**
 * Where a dish or drink is prepared. Every order is split into one ticket per station, so the
 * bar only sees drinks, the pizzeria only pizzas, and each one marks its own ticket as served.
 */
public final class Station {

    public static final String KITCHEN = "kitchen";
    public static final String BAR = "bar";
    public static final String PIZZERIA = "pizzeria";

    public static final String[] ALL = {KITCHEN, BAR, PIZZERIA};

    private Station() {
    }

    /** The station of a menu item; older items only know "Food" / "Drink". */
    public static String of(MenuItem item) {
        return of(item.getStation(), item.getType());
    }

    public static String of(OrderItem item) {
        return of(item.getStation(), item.getType());
    }

    public static String of(String station, String type) {
        if (station != null && !station.isEmpty()) return station;
        return "Drink".equalsIgnoreCase(type) ? BAR : KITCHEN;
    }

    /** The station a preparer works at, or null for roles that see every station. */
    public static String ofRole(String role) {
        if ("kitchen_preparer".equals(role)) return KITCHEN;
        if ("barkeeper_preparer".equals(role)) return BAR;
        if ("pizzeria_preparer".equals(role)) return PIZZERIA;
        return null;
    }

    public static int label(String station) {
        if (BAR.equals(station)) return R.string.station_bar;
        if (PIZZERIA.equals(station)) return R.string.station_pizzeria;
        return R.string.station_kitchen;
    }
}
