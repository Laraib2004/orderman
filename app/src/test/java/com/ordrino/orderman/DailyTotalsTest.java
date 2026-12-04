package com.ordrino.orderman;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

import java.util.HashMap;
import java.util.Map;

public class DailyTotalsTest {

    private static Map<String, Object> sale(String method, String via, long total, long tip, String receipt, boolean confirmed) {
        Map<String, Object> sale = new HashMap<>();
        sale.put(Sale.METHOD, method);
        sale.put(Sale.VIA, via);
        sale.put(Sale.TOTAL_CENTS, total);
        sale.put(Sale.TIP_CENTS, tip);
        sale.put(Sale.RECEIPT, receipt);
        sale.put(Sale.RECEIPT_CONFIRMED, confirmed);
        return sale;
    }

    @Test
    public void moneyIsSplitByMethodAndCardRoute() {
        DailyTotals sum = new DailyTotals();
        sum.add(sale(Sale.CASH, null, 2_450, 200, Sale.RECEIPT_EPSON, true));
        sum.add(sale(Sale.CARD, "nexi", 3_000, 0, Sale.RECEIPT_EPSON, true));
        sum.add(sale(Sale.CARD, "nexi", 1_000, 100, Sale.RECEIPT_EPSON, true));
        sum.add(sale(Sale.CARD, "own_terminal", 500, 0, Sale.RECEIPT_EPSON, false));

        assertEquals(4, sum.payments);
        assertEquals(2_450, sum.cashCents);
        assertEquals(4_500, sum.cardCents);
        assertEquals(Long.valueOf(4_000), sum.cardByVia.get("nexi"));
        assertEquals(Long.valueOf(500), sum.cardByVia.get("own_terminal"));
        assertEquals(300, sum.tipCents);
        assertEquals(6_950, sum.totalCents());
        assertEquals(4, sum.epsonReceipts);
        assertEquals(6_950, sum.epsonCents);
        assertEquals(1, sum.receiptsNotConfirmed);
    }

    @Test
    public void printerTotalIsComparedWithTheEpsonReceipts() {
        DailyTotals sum = new DailyTotals();
        sum.add(sale(Sale.CASH, null, 1_000, 0, Sale.RECEIPT_EPSON, true));
        // A-Cube and own-register sales are not on the Epson printer
        sum.add(sale(Sale.CARD, "stripe", 2_000, 0, Sale.RECEIPT_ACUBE, true));
        sum.add(sale(Sale.ON_REGISTER, null, 700, 0, Sale.RECEIPT_REGISTER, true));

        assertEquals(1_000, sum.epsonCents);
        assertEquals(700, sum.registerCents);
        assertEquals(Long.valueOf(0), sum.differenceTo(1_000L));
        assertEquals(Long.valueOf(250), sum.differenceTo(1_250L)); // e.g. a receipt typed on the printer
        assertNull(sum.differenceTo(null));
    }

    @Test
    public void nothingToCloseIsAllZero() {
        DailyTotals sum = new DailyTotals();
        assertEquals(0, sum.payments);
        assertEquals(0, sum.totalCents());
        assertEquals(Long.valueOf(0), sum.differenceTo(0L));
    }
}
