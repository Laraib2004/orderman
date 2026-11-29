package com.ordrino.orderman;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class VatRateTest {

    @Test
    public void storedRatesFindTheirOption() {
        assertEquals("10", VatRate.ALL.get(VatRate.indexOf("10")).code);
        assertEquals("22", VatRate.ALL.get(VatRate.indexOf("22.0")).code);
        assertEquals("4", VatRate.ALL.get(VatRate.indexOf("4 %")).code);
        assertEquals("5", VatRate.ALL.get(VatRate.indexOf("5,00")).code);
    }

    @Test
    public void missingOrUnknownRatesFallBackToRestaurantRate() {
        assertEquals(VatRate.DEFAULT_CODE, VatRate.ALL.get(VatRate.indexOf(null)).code);
        assertEquals(VatRate.DEFAULT_CODE, VatRate.ALL.get(VatRate.indexOf("17")).code);
        assertEquals(VatRate.DEFAULT_CODE, VatRate.ALL.get(VatRate.indexOf("abc")).code);
    }
}
