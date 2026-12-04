package com.ordrino.orderman;

import java.util.Map;
import java.util.TreeMap;

/**
 * The money of all sales not closed yet (see {@link Sale}): what the daily closing shows and saves.
 * Plain Java, so the arithmetic is tested without Firestore.
 */
final class DailyTotals {

    int payments;
    long cashCents;
    long cardCents;
    /** Card money by route: stripe, sumup, nexi, own_terminal. */
    final Map<String, Long> cardByVia = new TreeMap<>();
    long registerCents;
    long tipCents;
    /** Everything that should be on the Epson printer's day: receipts it printed for Ordrino. */
    long epsonCents;
    int epsonReceipts;
    /** Receipts staff confirmed by hand ("it printed") because the printer didn't answer. */
    int receiptsNotConfirmed;

    void add(Map<String, Object> sale) {
        long total = number(sale.get(Sale.TOTAL_CENTS));
        payments++;
        tipCents += number(sale.get(Sale.TIP_CENTS));
        String method = (String) sale.get(Sale.METHOD);
        if (Sale.CASH.equals(method)) {
            cashCents += total;
        } else if (Sale.CARD.equals(method)) {
            cardCents += total;
            String via = sale.get(Sale.VIA) instanceof String ? (String) sale.get(Sale.VIA) : "other";
            cardByVia.put(via, cardByVia.getOrDefault(via, 0L) + total);
        } else {
            registerCents += total;
        }
        if (Sale.RECEIPT_EPSON.equals(sale.get(Sale.RECEIPT))) {
            epsonCents += total;
            epsonReceipts++;
            if (!Boolean.TRUE.equals(sale.get(Sale.RECEIPT_CONFIRMED))) receiptsNotConfirmed++;
        }
    }

    long totalCents() {
        return cashCents + cardCents + registerCents;
    }

    /** printer minus Ordrino; null when the printer gave no day amount. */
    Long differenceTo(Long printerDailyCents) {
        return printerDailyCents == null ? null : printerDailyCents - epsonCents;
    }

    private static long number(Object value) {
        return value instanceof Number ? ((Number) value).longValue() : 0;
    }
}
