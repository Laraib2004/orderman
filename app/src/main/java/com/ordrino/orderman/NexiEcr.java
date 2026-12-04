package com.ordrino.orderman;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;

/**
 * Nexi card terminals on the restaurant's network, through Nexi's ECR protocol (derived from the
 * Italian "Protocollo 17"): the phone sends the amount, the guest pays on the terminal, and the
 * terminal answers with the result. See developer.nexigroup.com/traditionalpos.
 *
 * Every packet is STX + ASCII message + ETX + LRC, and the other side confirms it with ACK (or NAK:
 * send again, up to 3 times). The LRC is the XOR of STX..ETX starting from 0x7F.
 *
 * If the answer of a payment gets lost (Wi-Fi gone), the terminal's last result ('G') tells whether
 * the guest paid: its sequence number (STAN) differs from the one read before the payment only
 * when a new transaction took place. So a lost answer never leads to charging the guest twice.
 */
final class NexiEcr {

    static final byte STX = 0x02;
    static final byte ETX = 0x03;
    static final byte ACK = 0x06;
    static final byte NAK = 0x15;
    // Progress messages the terminal may send while the guest pays: SOH ... EOT, never confirmed
    static final byte SOH = 0x01;
    static final byte EOT = 0x04;

    private static final int CONNECT_TIMEOUT_MS = 5_000;
    private static final int ACK_TIMEOUT_MS = 5_000;
    // The guest has to find the card, maybe type the PIN
    static final int PAYMENT_TIMEOUT_MS = 180_000;
    private static final int RESULT_TIMEOUT_MS = 20_000;
    // Before a payment: a terminal without a saved result must not hold the waiter up
    static final int QUICK_RESULT_TIMEOUT_MS = 5_000;
    private static final int MAX_SENDS = 3;

    /** The terminal's answer to a payment, or its last saved result. */
    static final class Result {
        final String code;           // "00" approved, "01" declined, other codes see Nexi docs
        final String description;    // reason of a declined payment, as the terminal says it
        final String authorization;  // authorization code of an approved payment
        final String stan;           // transaction sequence number
        final String terminalId;

        Result(String code, String description, String authorization, String stan, String terminalId) {
            this.code = code;
            this.description = description;
            this.authorization = authorization;
            this.stan = stan;
            this.terminalId = terminalId;
        }

        boolean approved() {
            return "00".equals(code);
        }
    }

    /** The terminal could not be reached, or stopped answering (the outcome may be unknown). */
    static final class EcrException extends IOException {
        /** True once the payment request reached the terminal: the guest may have paid. */
        final boolean mayHavePaid;

        EcrException(String message, boolean mayHavePaid) {
            super(message);
            this.mayHavePaid = mayHavePaid;
        }
    }

    private final String host;
    private final int port;
    private final String terminalId;
    private final String cashRegisterId;

    /** terminalId and cashRegisterId may be empty: "00000000" tells the terminal not to check them. */
    NexiEcr(String host, int port, String terminalId, String cashRegisterId) {
        this.host = host;
        this.port = port;
        this.terminalId = digits(terminalId, 8);
        this.cashRegisterId = digits(cashRegisterId, 8);
    }

    // ---- Messages ----

    /** Payment request 'P': 167 characters. */
    String paymentMessage(int amountCents) {
        return terminalId + '0' + 'P' + cashRegisterId
                + '0'                       // no additional data message
                + "00"                      // reserved
                + '0'                       // card not yet in the terminal
                + '0'                       // any card, the guest chooses on co-branded cards
                + digits(String.valueOf(amountCents), 8)
                + spaces(128)               // no extra text on the terminal's receipt
                + "00000000";               // reserved
    }

    /** "Send last result" request 'G'. */
    String lastResultMessage() {
        return terminalId + '0' + 'G' + cashRegisterId + '0' + "000";
    }

    static byte[] frame(String message) {
        byte[] body = message.getBytes(StandardCharsets.US_ASCII);
        byte[] out = new byte[body.length + 3];
        out[0] = STX;
        System.arraycopy(body, 0, out, 1, body.length);
        out[out.length - 2] = ETX;
        out[out.length - 1] = lrc(out, out.length - 1);
        return out;
    }

    static byte[] control(byte code) {
        byte[] out = {code, ETX, 0};
        out[2] = lrc(out, 2);
        return out;
    }

    static byte lrc(byte[] bytes, int length) {
        int x = 0x7F;
        for (int i = 0; i < length; i++) x ^= bytes[i] & 0xFF;
        return (byte) x;
    }

    /** Reads a payment result message ('E', or 'V' with currency data); null for other messages. */
    static Result parseResult(String message) {
        if (message.length() < 12) return null;
        char code = message.charAt(9);
        if (code != 'E' && code != 'V') return null;
        String result = message.substring(10, 12);
        boolean ok = "00".equals(result);
        String description = !ok && message.length() >= 36 ? message.substring(12, 36).trim() : "";
        String authorization = ok && message.length() >= 40 ? message.substring(34, 40).trim() : "";
        String stan = message.length() >= 65 ? message.substring(59, 65) : "";
        return new Result(result, description, authorization, stan, message.substring(0, 8));
    }

    // ---- Talking to the terminal ----

    /**
     * Pays amountCents on the terminal and waits for the guest. Throws EcrException when the
     * terminal can't be reached (nothing paid) or stops answering (mayHavePaid: ask lastResult()).
     */
    Result pay(int amountCents) throws EcrException {
        return exchange(paymentMessage(amountCents), PAYMENT_TIMEOUT_MS);
    }

    /** The terminal's last saved payment result. */
    Result lastResult() throws EcrException {
        return lastResult(RESULT_TIMEOUT_MS);
    }

    Result lastResult(int timeoutMs) throws EcrException {
        return exchange(lastResultMessage(), timeoutMs);
    }

    private Result exchange(String message, int answerTimeoutMs) throws EcrException {
        boolean delivered = false;
        try (Socket socket = new Socket()) {
            socket.setTcpNoDelay(true);
            socket.connect(new InetSocketAddress(host, port), CONNECT_TIMEOUT_MS);
            InputStream in = socket.getInputStream();
            OutputStream out = socket.getOutputStream();

            send(socket, in, out, frame(message));
            delivered = true;

            socket.setSoTimeout(answerTimeoutMs);
            while (true) {
                String received = readMessage(in, out);
                Result result = parseResult(received);
                if (result != null) return result;
                // Other messages (e.g. receipt lines) are confirmed and skipped
            }
        } catch (EcrException e) {
            throw e;
        } catch (SocketTimeoutException e) {
            throw new EcrException("The card terminal did not answer in time.", delivered);
        } catch (IOException e) {
            throw new EcrException(delivered ? "The connection to the card terminal was lost."
                    : "The card terminal could not be reached: " + e.getMessage(), delivered);
        }
    }

    // Sends a packet until the terminal confirms it with ACK
    private void send(Socket socket, InputStream in, OutputStream out, byte[] packet) throws IOException {
        socket.setSoTimeout(ACK_TIMEOUT_MS);
        for (int attempt = 1; attempt <= MAX_SENDS; attempt++) {
            out.write(packet);
            out.flush();
            try {
                int first = readSkippingProgress(in);
                byte[] tail = readExactly(in, 2);
                if (first == ACK && tail[0] == ETX) return;
                // NAK (or noise): send again
            } catch (SocketTimeoutException e) {
                // No confirmation: send again
            }
        }
        throw new EcrException("The card terminal did not accept the request.", false);
    }

    // Reads the next valid data packet, confirms it and returns its message
    private String readMessage(InputStream in, OutputStream out) throws IOException {
        for (int attempt = 1; ; attempt++) {
            int first = readSkippingProgress(in);
            if (first != STX) continue; // stray ACK/NAK or noise
            ByteArrayOutputStream packet = new ByteArrayOutputStream();
            packet.write(STX);
            int b;
            while ((b = in.read()) != ETX) {
                if (b == -1) throw new IOException("closed");
                packet.write(b);
            }
            packet.write(ETX);
            int received = in.read();
            if (received == -1) throw new IOException("closed");
            byte[] bytes = packet.toByteArray();
            if ((byte) received == lrc(bytes, bytes.length)) {
                out.write(control(ACK));
                out.flush();
                return new String(bytes, 1, bytes.length - 2, StandardCharsets.US_ASCII);
            }
            out.write(control(NAK));
            out.flush();
            if (attempt >= MAX_SENDS) throw new IOException("damaged answer");
        }
    }

    private static int readSkippingProgress(InputStream in) throws IOException {
        while (true) {
            int b = in.read();
            if (b == -1) throw new IOException("closed");
            if (b != SOH) return b;
            // Skip the progress message up to EOT
            while ((b = in.read()) != EOT) {
                if (b == -1) throw new IOException("closed");
            }
        }
    }

    private static byte[] readExactly(InputStream in, int count) throws IOException {
        byte[] out = new byte[count];
        for (int i = 0; i < count; i++) {
            int b = in.read();
            if (b == -1) throw new IOException("closed");
            out[i] = (byte) b;
        }
        return out;
    }

    // Right-aligned digits, '0'-padded; longer values keep their last digits
    static String digits(String value, int width) {
        String clean = value == null ? "" : value.replaceAll("\\D", "");
        if (clean.length() >= width) return clean.substring(clean.length() - width);
        StringBuilder out = new StringBuilder();
        for (int i = clean.length(); i < width; i++) out.append('0');
        return out.append(clean).toString();
    }

    private static String spaces(int count) {
        StringBuilder out = new StringBuilder(count);
        for (int i = 0; i < count; i++) out.append(' ');
        return out.toString();
    }
}
