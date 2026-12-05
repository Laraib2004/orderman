package com.ordrino.orderman;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Epson fiscal printers ("registratore telematico", e.g. FP-81 II RT, FP-90III RT) on the
 * restaurant's Wi-Fi. The phone sends the sale as Epson Fiscal ePOS-Print XML; the printer
 * prints the receipt and transmits it to the Agenzia delle Entrate itself, so no A-Cube is needed.
 *
 * VAT is configured on the printer in "departments" (reparti); each restaurant tells Ordrino
 * which department number has which VAT rate (see {@link #departmentFor}).
 */
public final class EpsonFiscalPrinter {

    /** One receipt line: name, units, price per unit, VAT code ("10", "22", ...). */
    public static final class Line {
        final String description;
        final int quantity;
        final double unitPrice;
        final String vatCode;

        public Line(String description, int quantity, double unitPrice, String vatCode) {
            this.description = description;
            this.quantity = quantity;
            this.unitPrice = unitPrice;
            this.vatCode = vatCode;
        }
    }

    public static final String TIP_DEPARTMENT_KEY = "tip";
    private static final String PATH = "/cgi-bin/fpmate.cgi?devid=local_printer&timeout=20000";
    private static final int CONNECT_TIMEOUT_MS = 8_000;
    private static final int TIMEOUT_MS = 25_000;

    /** Nothing reached the printer, so nothing was printed: printing again is safe. */
    public static final class UnreachableException extends IOException {
        UnreachableException() {
            super("The printer could not be reached, so nothing was printed.");
        }
    }

    /** The receipt was sent but no answer came back: it may or may not have printed. */
    public static final class NoAnswerException extends IOException {
        NoAnswerException() {
            super("The printer did not answer in time. The receipt MAY have printed.");
        }
    }

    /** A printer error in the app's language, for staff. */
    public static String describe(Context context, Exception e) {
        if (e instanceof UnreachableException) return context.getString(R.string.epson_unreachable);
        if (e instanceof NoAnswerException) return context.getString(R.string.epson_no_answer);
        if (e instanceof NotLocalException) return context.getString(R.string.epson_ip_not_local);
        return e.getMessage();
    }

    /** The address is not on the restaurant's own network. */
    public static final class NotLocalException extends IOException {
        NotLocalException() {
            super("The printer address must be a local network address like 192.168.1.50.");
        }
    }
    private static final int MAX_DESCRIPTION = 38; // printer line width

    private EpsonFiscalPrinter() {
    }

    // ---- XML ----

    /** The fiscal receipt as Epson XML. {@code card} selects electronic payment instead of cash. */
    static String receiptXml(List<Line> lines, double tip, boolean card, Map<String, String> departments) {
        StringBuilder body = new StringBuilder();
        body.append("<printerFiscalReceipt>");
        body.append("<beginFiscalReceipt operator=\"1\" />");
        long totalCents = 0;
        for (Line line : lines) {
            body.append("<printRecItem operator=\"1\" description=\"").append(escape(shorten(line.description)))
                    .append("\" quantity=\"").append(line.quantity)
                    .append("\" unitPrice=\"").append(amount(line.unitPrice))
                    .append("\" department=\"").append(departmentFor(line.vatCode, departments))
                    .append("\" justification=\"1\" />");
            totalCents += (long) Money.toCents(line.unitPrice) * line.quantity;
        }
        if (Money.toCents(tip) > 0) {
            // Tips are not subject to VAT: the restaurant's technician sets up a department for them
            body.append("<printRecItem operator=\"1\" description=\"MANCIA\" quantity=\"1\" unitPrice=\"")
                    .append(amount(tip)).append("\" department=\"")
                    .append(departmentFor(TIP_DEPARTMENT_KEY, departments)).append("\" justification=\"1\" />");
            totalCents += Money.toCents(tip);
        }
        String total = amount(totalCents / 100.0);
        if (card) {
            body.append("<printRecTotal operator=\"1\" description=\"PAGAMENTO ELETTRONICO\" payment=\"")
                    .append(total).append("\" paymentType=\"2\" index=\"1\" justification=\"1\" />");
        } else {
            body.append("<printRecTotal operator=\"1\" description=\"CONTANTI\" payment=\"")
                    .append(total).append("\" paymentType=\"0\" index=\"1\" justification=\"1\" />");
        }
        body.append("<endFiscalReceipt operator=\"1\" />");
        body.append("</printerFiscalReceipt>");
        return envelope(body.toString());
    }

    /** Asks the printer for its state without printing anything ("Test printer"). */
    static String statusXml() {
        return envelope("<printerCommand><queryPrinterStatus operator=\"1\" statusType=\"1\" /></printerCommand>");
    }

    /** Daily reports: the X reading only prints totals, the Z closing ends the fiscal day. */
    public enum Report {
        READING("printXReport"),
        CLOSING("printXZReport"); // X reading on paper, then the Z closing

        final String command;

        Report(String command) {
            this.command = command;
        }
    }

    // The closing also sends the day to the Agenzia delle Entrate, which takes a while
    private static final int CLOSING_TIMEOUT_MS = 90_000;

    static String reportXml(Report report) {
        String timeout = report == Report.CLOSING ? " timeout=\"" + (CLOSING_TIMEOUT_MS - 10_000) + "\"" : "";
        return envelope("<printerFiscalReport><" + report.command + " operator=\"1\"" + timeout
                + " /></printerFiscalReport>");
    }

    static String envelope(String body) {
        return "<?xml version=\"1.0\" encoding=\"utf-8\"?>"
                + "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\"><s:Body>"
                + body + "</s:Body></s:Envelope>";
    }

    /**
     * Printer department for a VAT code (or "tip"). Restaurants can override every number in
     * Restaurant details; these defaults are a common Italian set-up.
     */
    static String departmentFor(String vatCode, Map<String, String> departments) {
        String key = vatCode == null ? VatRate.DEFAULT_CODE : vatCode;
        if (departments != null) {
            String configured = departments.get(key);
            if (configured != null && configured.matches("\\d{1,2}")) return configured;
        }
        switch (key) {
            case "22": return "1";
            case "10": return "2";
            case "4": return "3";
            case "5": return "4";
            case TIP_DEPARTMENT_KEY: return "5";
            default: return "2";
        }
    }

    // Italian printers expect a decimal comma: 9,50
    static String amount(double euros) {
        return String.format(Locale.ITALY, "%.2f", Money.round(euros));
    }

    private static String shorten(String text) {
        String clean = text == null ? "Articolo" : text.trim();
        return clean.length() > MAX_DESCRIPTION ? clean.substring(0, MAX_DESCRIPTION) : clean;
    }

    static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&apos;");
    }

    // ---- Network ----

    /** Result of one printer request. */
    public static final class Result {
        public final boolean success;
        /** Text resource explaining a failure; {@link #code} fills in R.string.epson_refused_code */
        public final int messageRes;
        public final String code;
        /**
         * What the printer reports back, e.g. fiscalReceiptNumber, zRepNumber, serialNumber,
         * fiscalReceiptAmount and, after a closing, dailyAmount. Empty when it sent nothing.
         */
        public final Map<String, String> info;
        /** The response's status attribute: a number, e.g. ticket printers' ASB bits. "" if none. */
        public final String status;

        Result(boolean success, int messageRes, String code, Map<String, String> info, String status) {
            this.success = success;
            this.messageRes = messageRes;
            this.code = code;
            this.info = info;
            this.status = status;
        }

        public String message(Context context) {
            return context.getString(messageRes, code);
        }

        /** The printer has no paper (or, for fiscal printers, also an open cover or offline). */
        public boolean paperOut() {
            return !success && "EPTR_REC_EMPTY".equals(code);
        }

        /**
         * The roll is almost finished. Ticket printers set bit 0x00020000 ("roll paper near end")
         * in status; fiscal printers report it as the first digit 2 of printerStatus.
         */
        public boolean paperLow() {
            String fiscal = info.get("printerStatus");
            if (fiscal != null && fiscal.startsWith("2")) return true;
            try {
                return (Long.parseLong(status.trim()) & 0x00020000L) != 0;
            } catch (NumberFormatException e) {
                return false;
            }
        }
    }

    /** Prints a fiscal receipt. Blocking: call from a background thread. */
    public static Result printReceipt(String printerIp, List<Line> lines, double tip, boolean card,
                                      Map<String, String> departments) throws IOException {
        return parse(post(printerIp, receiptXml(lines, tip, card, departments), TIMEOUT_MS));
    }

    /** Checks that the printer answers. Blocking: call from a background thread. */
    public static Result checkStatus(String printerIp) throws IOException {
        return parse(post(printerIp, statusXml(), TIMEOUT_MS));
    }

    /** Prints the X reading or does the Z closing. Blocking: call from a background thread. */
    public static Result printReport(String printerIp, Report report) throws IOException {
        return parse(post(printerIp, reportXml(report), report == Report.CLOSING ? CLOSING_TIMEOUT_MS : TIMEOUT_MS));
    }

    // The answer looks like <response success="true" code="" status="2"><addInfo>...</addInfo></response>
    static Result parse(String response) {
        Matcher success = Pattern.compile("<response[^>]*success=\"(true|false)\"").matcher(response);
        Matcher statusAttribute = Pattern.compile("<response[^>]*\\sstatus=\"([^\"]*)\"").matcher(response);
        String status = statusAttribute.find() ? statusAttribute.group(1) : "";
        if (!success.find()) return new Result(false, R.string.epson_unknown_answer, "", new HashMap<>(), status);
        Map<String, String> info = new HashMap<>();
        Matcher field = Pattern.compile("<(\\w+)>([^<]*)</\\1>").matcher(response);
        while (field.find()) {
            if (!"elementList".equals(field.group(1))) info.put(field.group(1), field.group(2).trim());
        }
        if ("true".equals(success.group(1))) return new Result(true, R.string.epson_test_ok, "", info, status);
        Matcher code = Pattern.compile("code=\"([^\"]*)\"").matcher(response);
        String reason = code.find() ? code.group(1) : "";
        return new Result(false, explain(reason), reason, info, status);
    }

    /** An amount as the printer writes it ("1.332,33") in cents, or null if there is none. */
    static Long cents(String printerAmount) {
        if (printerAmount == null || printerAmount.trim().isEmpty()) return null;
        try {
            return Math.round(Double.parseDouble(printerAmount.trim().replace(".", "").replace(',', '.')) * 100);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    // Codes from Epson's "ePOS Fiscal Print Solution Development Guide", chapter 6.2
    private static int explain(String code) {
        switch (code) {
            case "PRINTER ERROR": // with a space, as the printer sends it
            case "PRINTER_ERROR": return R.string.epson_error;
            case "EPTR_REC_EMPTY": return R.string.epson_paper_cover_offline;
            case "EPTR_COVER_OPEN": return R.string.epson_paper_cover_offline; // ticket printers
            case "FP_NO_ANSWER":
            case "LAN_TIME_OUT": return R.string.epson_did_not_answer;
            case "": return R.string.epson_refused;
            default: return R.string.epson_refused_code;
        }
    }

    /**
     * Plain HTTP over a socket: the printer only speaks HTTP on the local network. Only
     * private-network addresses are allowed, so receipts never travel over the internet
     * unencrypted (release builds otherwise allow HTTPS only).
     */
    static String post(String printerIp, String xml, int timeoutMs) throws IOException {
        return post(printerIp, PATH, xml, timeoutMs);
    }

    /** Also used for ticket printers (TicketPrinter), which answer on another path. */
    static String post(String printerIp, String path, String xml, int timeoutMs) throws IOException {
        if (!isLocalAddress(printerIp)) {
            throw new NotLocalException();
        }
        byte[] body = xml.getBytes(StandardCharsets.UTF_8);
        String header = "POST " + path + " HTTP/1.1\r\n"
                + "Host: " + printerIp + "\r\n"
                + "Content-Type: text/xml; charset=utf-8\r\n"
                + "Content-Length: " + body.length + "\r\n"
                + "Connection: close\r\n\r\n";
        try (Socket socket = new Socket()) {
            try {
                socket.connect(new InetSocketAddress(printerIp, 80), CONNECT_TIMEOUT_MS);
            } catch (IOException e) {
                throw new UnreachableException();
            }
            socket.setSoTimeout(timeoutMs);
            OutputStream out = socket.getOutputStream();
            out.write(header.getBytes(StandardCharsets.US_ASCII));
            out.write(body);
            out.flush();
            InputStream in = socket.getInputStream();
            ByteArrayOutputStream response = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int read;
            try {
                while ((read = in.read(buffer)) != -1) response.write(buffer, 0, read);
            } catch (java.net.SocketTimeoutException e) {
                throw new NoAnswerException();
            }
            return response.toString("UTF-8");
        }
    }

    static boolean isLocalAddress(String ip) {
        if (ip == null || !ip.trim().matches("\\d{1,3}(\\.\\d{1,3}){3}")) return false;
        try {
            return InetAddress.getByName(ip.trim()).isSiteLocalAddress();
        } catch (IOException e) {
            return false;
        }
    }
}
