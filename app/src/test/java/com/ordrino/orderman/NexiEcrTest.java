package com.ordrino.orderman;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.After;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;

/** The ECR protocol against a simulated Nexi terminal on localhost. */
public class NexiEcrTest {

    private static final String TID = "12345678";
    private FakeTerminal terminal;

    @After
    public void stop() throws IOException {
        if (terminal != null) terminal.close();
    }

    // Approved answer 'E' (71 characters) as the terminal sends it
    private static String approved(String stan) {
        return TID + "0E00" + "0000000000000001234" + "CLI" + "AUT123" + "3381930" + "2"
                + "ACQ00000001" + stan + "000042";
    }

    private static String declined(String reason) {
        StringBuilder text = new StringBuilder(reason);
        while (text.length() < 24) text.append(' ');
        return TID + "0E01" + text + "00000000000" + "1" + "ACQ00000001" + "000099" + "000043";
    }

    @Test
    public void framesFollowNexisLrc() {
        // Nexi's own sample sends ACK as 06 03 7A
        assertArrayEquals(new byte[]{0x06, 0x03, 0x7A}, NexiEcr.control(NexiEcr.ACK));
        byte[] frame = NexiEcr.frame("AB");
        assertEquals(NexiEcr.STX, frame[0]);
        assertEquals(NexiEcr.ETX, frame[3]);
        assertEquals((byte) (0x7F ^ 0x02 ^ 'A' ^ 'B' ^ 0x03), frame[4]);
    }

    @Test
    public void paymentMessageHasNexisLayout() {
        String message = new NexiEcr("x", 1, TID, "").paymentMessage(2450);
        assertEquals(167, message.length());
        assertEquals(TID, message.substring(0, 8));
        assertEquals('P', message.charAt(9));
        assertEquals("00000000", message.substring(10, 18)); // cash register id not checked
        assertEquals("00002450", message.substring(23, 31)); // positions 24-31: cents
        assertEquals("00000000", message.substring(159));
        assertEquals(22, new NexiEcr("x", 1, TID, "").lastResultMessage().length());
    }

    @Test
    public void approvedPayment() throws Exception {
        terminal = new FakeTerminal(request -> {
            assertEquals('P', request.charAt(9));
            assertEquals("00002450", request.substring(23, 31));
            return Collections.singletonList(approved("000777"));
        });
        NexiEcr.Result result = terminal.ecr().pay(2450);
        assertTrue(result.approved());
        assertEquals("AUT123", result.authorization);
        assertEquals("000777", result.stan);
        assertTrue("the phone confirms the answer", terminal.acksReceived() >= 1);
    }

    @Test
    public void declinedPaymentGivesTheReason() throws Exception {
        terminal = new FakeTerminal(request -> Collections.singletonList(declined("CARTA RIFIUTATA")));
        NexiEcr.Result result = terminal.ecr().pay(1000);
        assertFalse(result.approved());
        assertEquals("01", result.code);
        assertEquals("CARTA RIFIUTATA", result.description);
    }

    @Test
    public void requestIsSentAgainAfterNak() throws Exception {
        terminal = new FakeTerminal(request -> Collections.singletonList(approved("000001")));
        terminal.nakFirstRequests = 2;
        assertTrue(terminal.ecr().pay(500).approved());
        assertEquals(3, terminal.requestsSeen);
    }

    @Test
    public void damagedAnswerIsRefusedAndSentAgain() throws Exception {
        terminal = new FakeTerminal(request -> Collections.singletonList(approved("000002")));
        terminal.damageFirstAnswer = true;
        assertTrue(terminal.ecr().pay(500).approved());
        assertEquals(1, terminal.naksReceived);
    }

    @Test
    public void unreachableTerminalMeansNothingWasPaid() throws Exception {
        int freePort;
        try (ServerSocket probe = new ServerSocket(0)) {
            freePort = probe.getLocalPort();
        }
        try {
            new NexiEcr("127.0.0.1", freePort, TID, "").pay(500);
            fail();
        } catch (NexiEcr.EcrException e) {
            assertFalse(e.mayHavePaid);
        }
    }

    @Test
    public void lostAnswerIsFoundWithTheLastResult() throws Exception {
        // The terminal takes the payment, then the connection drops before the answer
        terminal = new FakeTerminal(request -> request.charAt(9) == 'G'
                ? Collections.singletonList(approved("000778")) : null);
        try {
            terminal.ecr().pay(2450);
            fail();
        } catch (NexiEcr.EcrException e) {
            assertTrue(e.mayHavePaid);
        }
        NexiEcr.Result last = terminal.ecr().lastResult();
        assertTrue(last.approved());
        assertEquals("000778", last.stan);
    }

    // ---- A terminal on localhost speaking Nexi's protocol ----

    interface Script {
        /** The messages to answer with; null closes the connection without answering. */
        List<String> answer(String request);
    }

    static final class FakeTerminal implements AutoCloseable {
        private final ServerSocket server;
        private final Thread thread;
        private volatile AssertionError failure;
        volatile int requestsSeen;
        volatile int nakFirstRequests;
        volatile boolean damageFirstAnswer;
        volatile int naksReceived;
        private volatile int acks;

        FakeTerminal(Script script) throws IOException {
            server = new ServerSocket(0);
            thread = new Thread(() -> {
                while (!server.isClosed()) {
                    try (Socket socket = server.accept()) {
                        serve(socket, script);
                    } catch (AssertionError e) {
                        failure = e;
                    } catch (IOException ignored) {
                        // connection closed or server stopped
                    }
                }
            });
            thread.start();
        }

        NexiEcr ecr() {
            if (failure != null) throw failure;
            return new NexiEcr("127.0.0.1", server.getLocalPort(), TID, "");
        }

        /** ACKs the terminal got; pay() can return before the terminal's thread has read the last one. */
        int acksReceived() throws InterruptedException {
            long until = System.currentTimeMillis() + 2000;
            while (acks == 0 && System.currentTimeMillis() < until) Thread.sleep(10);
            return acks;
        }

        private void serve(Socket socket, Script script) throws IOException {
            InputStream in = socket.getInputStream();
            OutputStream out = socket.getOutputStream();
            String request;
            while (true) {
                request = readFrame(in);
                requestsSeen++;
                if (nakFirstRequests > 0) {
                    nakFirstRequests--;
                    out.write(NexiEcr.control(NexiEcr.NAK));
                    continue;
                }
                out.write(NexiEcr.control(NexiEcr.ACK));
                break;
            }
            List<String> answers = script.answer(request);
            if (answers == null) return; // connection drops
            // Progress message while the guest pays, never confirmed
            out.write(new byte[]{NexiEcr.SOH, 'I', 'N', 'S', 'E', 'R', 'I', 'S', 'C', 'I', NexiEcr.EOT});
            for (String answer : answers) {
                while (true) {
                    byte[] frame = NexiEcr.frame(answer);
                    if (damageFirstAnswer) {
                        damageFirstAnswer = false;
                        frame[frame.length - 1] ^= 0x55;
                    }
                    out.write(frame);
                    out.flush();
                    int reply = in.read();
                    in.read();
                    in.read();
                    if (reply == NexiEcr.ACK) {
                        acks++;
                        break;
                    }
                    naksReceived++;
                }
            }
        }

        private static String readFrame(InputStream in) throws IOException {
            if (in.read() != NexiEcr.STX) throw new IOException("no STX");
            ByteArrayOutputStream body = new ByteArrayOutputStream();
            int b;
            while ((b = in.read()) != NexiEcr.ETX) {
                if (b == -1) throw new IOException("closed");
                body.write(b);
            }
            int lrc = in.read();
            byte[] whole = new byte[body.size() + 2];
            whole[0] = NexiEcr.STX;
            System.arraycopy(body.toByteArray(), 0, whole, 1, body.size());
            whole[whole.length - 1] = NexiEcr.ETX;
            if ((byte) lrc != NexiEcr.lrc(whole, whole.length)) throw new AssertionError("bad LRC from the phone");
            return new String(body.toByteArray(), StandardCharsets.US_ASCII);
        }

        @Override
        public void close() throws IOException {
            server.close();
            try {
                thread.join(2000);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            if (failure != null) throw failure;
        }
    }

}
