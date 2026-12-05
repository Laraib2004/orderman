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
    public void paperOutAndPaperLowAreRecognised() {
        // Ticket printer (ePOS-Print): paper out, and printed with the roll nearly finished (bit 0x00020000)
        EpsonFiscalPrinter.Result out = EpsonFiscalPrinter.parse("<response xmlns=\"http://www.epson-pos.com/schemas/2011/03/epos-print\" "
                + "success=\"false\" code=\"EPTR_REC_EMPTY\" status=\"252641308\" battery=\"0\" />");
        assertTrue(out.paperOut());
        assertEquals("252641308", out.status);
        EpsonFiscalPrinter.Result low = EpsonFiscalPrinter.parse("<response success=\"true\" code=\"\" status=\"131074\" battery=\"0\"/>");
        assertTrue(low.success);
        assertTrue(low.paperLow());
        assertFalse(EpsonFiscalPrinter.parse("<response success=\"true\" code=\"\" status=\"2\" battery=\"0\"/>").paperLow());
        // Fiscal printer: out of paper or cover open, and paper low as printerStatus 2xxxx
        EpsonFiscalPrinter.Result fiscalOut = EpsonFiscalPrinter.parse("<response success=\"false\" code=\"EPTR_REC_EMPTY\" status=\"3\">"
                + "<addInfo><lastCommand>88</lastCommand><printerStatus>30110</printerStatus></addInfo></response>");
        assertTrue(fiscalOut.paperOut());
        assertFalse(fiscalOut.paperLow());
        assertTrue(EpsonFiscalPrinter.parse("<response success=\"true\" code=\"\" status=\"2\"><addInfo>"
                + "<printerStatus>20010</printerStatus></addInfo></response>").paperLow());
        assertFalse(EpsonFiscalPrinter.parse("<response success=\"true\" code=\"\" status=\"2\"><addInfo>"
                + "<printerStatus>00010</printerStatus></addInfo></response>").paperLow());
    }

    @Test
    public void receiptAnswerGivesNumberClosingAndSerial() {
        EpsonFiscalPrinter.Result result = EpsonFiscalPrinter.parse("<response success=\"true\" code=\"\" status=\"2\">"
                + "<addInfo><elementList>lastCommand,printerStatus,fiscalReceiptNumber,fiscalReceiptAmount,zRepNumber,serialNumber</elementList>"
                + "<lastCommand>74</lastCommand><printerStatus>20010</printerStatus>"
                + "<fiscalReceiptNumber>42</fiscalReceiptNumber><fiscalReceiptAmount>19,50</fiscalReceiptAmount>"
                + "<zRepNumber>118</zRepNumber><serialNumber>99IEB004001</serialNumber></addInfo></response>");
        assertTrue(result.success);
        assertEquals("42", result.info.get("fiscalReceiptNumber"));
        assertEquals("118", result.info.get("zRepNumber"));
        assertEquals("99IEB004001", result.info.get("serialNumber"));
        assertEquals(Long.valueOf(1950), EpsonFiscalPrinter.cents(result.info.get("fiscalReceiptAmount")));
        assertFalse(result.info.containsKey("elementList"));
    }

    @Test
    public void reportsUseTheFiscalReportCommands() {
        String reading = EpsonFiscalPrinter.reportXml(EpsonFiscalPrinter.Report.READING);
        assertTrue(reading.contains("<printerFiscalReport><printXReport operator=\"1\" /></printerFiscalReport>"));
        String closing = EpsonFiscalPrinter.reportXml(EpsonFiscalPrinter.Report.CLOSING);
        assertTrue(closing.contains("<printXZReport operator=\"1\" timeout=\""));
        assertFalse(closing.contains("printZReport operator")); // the X reading always comes with it
    }

    @Test
    public void printerAmountsBecomeCents() {
        assertEquals(Long.valueOf(33233), EpsonFiscalPrinter.cents("332,33"));
        assertEquals(Long.valueOf(133233), EpsonFiscalPrinter.cents("1.332,33"));
        assertEquals(Long.valueOf(0), EpsonFiscalPrinter.cents("0,00"));
        assertEquals(null, EpsonFiscalPrinter.cents(""));
        assertEquals(null, EpsonFiscalPrinter.cents("abc"));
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
