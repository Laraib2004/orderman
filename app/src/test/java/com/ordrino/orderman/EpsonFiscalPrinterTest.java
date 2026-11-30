package com.ordrino.orderman;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

public class EpsonFiscalPrinterTest {

    private static final Map<String, String> DEFAULTS = new HashMap<>();

    @Test
    public void cashReceiptHasLinesDepartmentsTipAndTotal() {
        String xml = EpsonFiscalPrinter.receiptXml(Arrays.asList(
                new EpsonFiscalPrinter.Line("Birra", 2, 4.5, "22"),
                new EpsonFiscalPrinter.Line("Pizza Margherita", 1, 9.0, "10")), 1.5, false, DEFAULTS);

        assertTrue(xml.contains("description=\"Birra\" quantity=\"2\" unitPrice=\"4,50\" department=\"1\""));
        assertTrue(xml.contains("description=\"Pizza Margherita\" quantity=\"1\" unitPrice=\"9,00\" department=\"2\""));
        assertTrue(xml.contains("description=\"MANCIA\" quantity=\"1\" unitPrice=\"1,50\" department=\"5\""));
        assertTrue(xml.contains("description=\"CONTANTI\" payment=\"19,50\" paymentType=\"0\" index=\"1\""));
        assertTrue(xml.startsWith("<?xml"));
        assertTrue(xml.contains("<beginFiscalReceipt") && xml.contains("<endFiscalReceipt"));
    }

    @Test
    public void cardReceiptIsAnElectronicPayment() {
        String xml = EpsonFiscalPrinter.receiptXml(Arrays.asList(
                new EpsonFiscalPrinter.Line("Pasta", 1, 14.0, "10")), 0, true, DEFAULTS);
        assertTrue(xml.contains("payment=\"14,00\" paymentType=\"2\" index=\"1\""));
        assertFalse(xml.contains("MANCIA"));
    }

    @Test
    public void restaurantDepartmentsOverrideTheDefaults() {
        Map<String, String> departments = new HashMap<>();
        departments.put("10", "7");
        departments.put("22", "abc"); // invalid -> default
        assertEquals("7", EpsonFiscalPrinter.departmentFor("10", departments));
        assertEquals("1", EpsonFiscalPrinter.departmentFor("22", departments));
    }

    @Test
    public void namesAreEscapedAndShortened() {
        String xml = EpsonFiscalPrinter.receiptXml(Arrays.asList(
                new EpsonFiscalPrinter.Line("Spaghetti all'amatriciana \"special\" & more and much more text", 1, 12.0, "10")),
                0, false, DEFAULTS);
        assertTrue(xml.contains("Spaghetti all&apos;amatriciana &quot;spe"));
        assertFalse(xml.contains("much more text"));
    }

    @Test
    public void printerAnswersAreUnderstood() {
        assertTrue(EpsonFiscalPrinter.parse("<response success=\"true\" code=\"\" status=\"2\"></response>").success);
        EpsonFiscalPrinter.Result paper = EpsonFiscalPrinter.parse("<response success=\"false\" code=\"EPTR_REC_EMPTY\" status=\"2\" />");
        assertFalse(paper.success);
        assertEquals(R.string.epson_paper_cover_offline, paper.messageRes);
        // Epson writes this code with a space
        assertEquals(R.string.epson_error,
                EpsonFiscalPrinter.parse("<response success=\"false\" code=\"PRINTER ERROR\" status=\"16\" />").messageRes);
        assertEquals(R.string.epson_did_not_answer,
                EpsonFiscalPrinter.parse("<response success=\"false\" code=\"LAN_TIME_OUT\" status=\"0\" />").messageRes);
        assertFalse(EpsonFiscalPrinter.parse("<html>404</html>").success);
    }

    @Test
    public void onlyLocalNetworkPrintersAreAllowed() {
        assertTrue(EpsonFiscalPrinter.isLocalAddress("192.168.1.50"));
        assertTrue(EpsonFiscalPrinter.isLocalAddress("10.0.0.7"));
        assertFalse(EpsonFiscalPrinter.isLocalAddress("8.8.8.8"));
        assertFalse(EpsonFiscalPrinter.isLocalAddress("printer.example.com"));
        assertFalse(EpsonFiscalPrinter.isLocalAddress(null));
    }
}
