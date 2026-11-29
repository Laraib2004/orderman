package com.ordrino.orderman;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class MoneyTest {

    @Test
    public void toCents_roundsInsteadOfTruncating() {
        // (int) (2.30 * 100) == 229, which put the wrong price on fiscal receipts
        assertEquals(230, Money.toCents(2.30));
        assertEquals(29, Money.toCents(0.29));
        assertEquals(435, Money.toCents(4.35));
        assertEquals(1999, Money.toCents(19.99));
    }

    @Test
    public void paidTableReachesZero() {
        double total = 2.2 + 1.1; // 3.3000000000000003
        double left = Money.round(total - 2.2 - 1.1);
        assertTrue(Money.isZeroOrLess(left));
        assertEquals(0.0, left, 0.0);
    }

    @Test
    public void parse_acceptsItalianDecimalComma() {
        assertEquals(2.5, Money.parse("2,50"), 0.0);
        assertEquals(2.5, Money.parse(" 2.50 "), 0.0);
    }
}
