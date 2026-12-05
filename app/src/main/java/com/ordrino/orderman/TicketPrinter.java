package com.ordrino.orderman;

import java.io.IOException;
import java.util.List;

/**
 * Order tickets ("comande") on an Epson ticket printer at a station (e.g. TM-m30, TM-T20) on the
 * restaurant's Wi-Fi. Non-fiscal: it prints with Epson ePOS-Print XML, which Epson documents
 * publicly; the fiscal receipts go through EpsonFiscalPrinter.
 */
final class TicketPrinter {

    private static final String PATH = "/cgi-bin/epos/service.cgi?devid=local_printer&timeout=10000";
    private static final int TIMEOUT_MS = 20_000;
    private static final String LINE = "------------------------------------------";

    private TicketPrinter() {
    }

    /** One ticket: a big table header, the station and time, then each dish with its note. */
    static String ticketXml(String title, String subtitle, List<OrderItem> items) {
        return ticketXml(null, null, title, subtitle, items);
    }

    /**
     * A ticket printed again because the paper ran out (or the printer stopped) in the middle of
     * it: a reversed banner and a note on top, so the kitchen doesn't make the order twice.
     */
    static String ticketXml(String reprintBanner, String reprintNote, String title, String subtitle,
                            List<OrderItem> items) {
        StringBuilder xml = new StringBuilder();
        xml.append("<epos-print xmlns=\"http://www.epson-pos.com/schemas/2011/03/epos-print\">");
        xml.append("<text lang=\"en\" smooth=\"true\"/>");
        if (reprintBanner != null) {
            xml.append("<text reverse=\"true\" width=\"2\" height=\"2\" em=\"true\"> ").append(text(reprintBanner))
                    .append(" &#10;</text>");
            xml.append("<text reverse=\"false\" width=\"1\" height=\"1\" em=\"true\">").append(text(reprintNote))
                    .append("&#10;</text>");
        }
        xml.append("<text width=\"2\" height=\"2\" em=\"true\">").append(text(title)).append("&#10;</text>");
        xml.append("<text width=\"1\" height=\"1\" em=\"false\">").append(text(subtitle)).append("&#10;")
                .append(LINE).append("&#10;</text>");
        for (OrderItem item : items) {
            xml.append("<text width=\"2\" height=\"1\" em=\"true\">")
                    .append(item.getQuantity()).append(" x ").append(text(item.getName())).append("&#10;</text>");
            String note = item.getNote();
            if (note != null && !note.trim().isEmpty()) {
                xml.append("<text width=\"1\" height=\"1\" em=\"false\">   &gt; ").append(text(note.trim()))
                        .append("&#10;</text>");
            }
        }
        xml.append("<text width=\"1\" height=\"1\" em=\"false\">").append(LINE).append("&#10;</text>");
        xml.append("<feed line=\"3\"/><cut type=\"feed\"/></epos-print>");
        return xml.toString();
    }

    /**
     * A change slip: a reversed "CHANGE" banner so it isn't mistaken for a new order, the
     * table, the station and time, then one line per change ("CANCEL 1 x Gulasch").
     */
    static String changeXml(String banner, String title, String subtitle, List<String> lines) {
        StringBuilder xml = new StringBuilder();
        xml.append("<epos-print xmlns=\"http://www.epson-pos.com/schemas/2011/03/epos-print\">");
        xml.append("<text lang=\"en\" smooth=\"true\"/>");
        xml.append("<text reverse=\"true\" width=\"2\" height=\"2\" em=\"true\"> ").append(text(banner))
                .append(" &#10;</text>");
        xml.append("<text reverse=\"false\" width=\"2\" height=\"2\" em=\"true\">").append(text(title)).append("&#10;</text>");
        xml.append("<text width=\"1\" height=\"1\" em=\"false\">").append(text(subtitle)).append("&#10;")
                .append(LINE).append("&#10;</text>");
        for (String line : lines) {
            xml.append("<text width=\"2\" height=\"1\" em=\"true\">").append(text(line)).append("&#10;</text>");
        }
        xml.append("<text width=\"1\" height=\"1\" em=\"false\">").append(LINE).append("&#10;</text>");
        xml.append("<feed line=\"3\"/><cut type=\"feed\"/></epos-print>");
        return xml.toString();
    }

    static String testXml(String text) {
        return "<epos-print xmlns=\"http://www.epson-pos.com/schemas/2011/03/epos-print\">"
                + "<text lang=\"en\" smooth=\"true\"/><text width=\"2\" height=\"2\">" + text(text) + "&#10;</text>"
                + "<feed line=\"3\"/><cut type=\"feed\"/></epos-print>";
    }

    /** Prints; blocking, call from a background thread. */
    static EpsonFiscalPrinter.Result print(String printerIp, String eposXml) throws IOException {
        return EpsonFiscalPrinter.parse(EpsonFiscalPrinter.post(printerIp, PATH,
                EpsonFiscalPrinter.envelope(eposXml), TIMEOUT_MS));
    }

    private static String text(String value) {
        return EpsonFiscalPrinter.escape(value == null ? "" : value);
    }
}
