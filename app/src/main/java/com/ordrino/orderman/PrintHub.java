package com.ordrino.orderman;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FieldValue;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.ListenerRegistration;

import java.text.DateFormat;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The one device that prints order tickets ("comande"): while Ordrino is open on it, every new
 * ticket (restaurants/{id}/orderQueue with printed_at null) goes to its station's ticket printer,
 * then gets printed_at. One device does it, not each waiter's phone, so a ticket is printed
 * even when the waiter's phone is on mobile data, and a printer out of paper is simply tried again.
 * The station screens keep working as before.
 */
final class PrintHub {

    private static final long RETRY_MS = 20_000;

    private static ListenerRegistration ticketsListener;
    private static ListenerRegistration restaurantListener;
    private static String runningFor;
    private static Map<String, String> stationPrinters = new HashMap<>();
    private static List<DocumentSnapshot> waiting = new ArrayList<>();
    private static final Set<String> printing = new HashSet<>();
    private static final Handler main = new Handler(Looper.getMainLooper());

    private PrintHub() {
    }

    /** Starts or stops printing on this device, as set in Printers.isPrintHub. */
    static synchronized void update(Context context, String restaurantId) {
        Context app = context.getApplicationContext();
        boolean wanted = restaurantId != null && Printers.isPrintHub(app, restaurantId);
        if (!wanted || !restaurantId.equals(runningFor)) stop();
        if (!wanted || restaurantId.equals(runningFor)) return;
        runningFor = restaurantId;
        FirebaseFirestore db = FirebaseFirestore.getInstance();
        restaurantListener = db.collection("restaurants").document(restaurantId).addSnapshotListener((doc, e) -> {
            if (doc == null) return;
            stationPrinters = Printers.stationsFrom(doc.get("station_printers"));
            printWaiting(app);
        });
        ticketsListener = db.collection("restaurants").document(restaurantId).collection("orderQueue")
                .whereEqualTo("printed_at", null)
                .addSnapshotListener((tickets, e) -> {
                    if (tickets == null) return;
                    waiting = new ArrayList<>(tickets.getDocuments());
                    printWaiting(app);
                });
    }

    static synchronized void stop() {
        if (ticketsListener != null) ticketsListener.remove();
        if (restaurantListener != null) restaurantListener.remove();
        ticketsListener = null;
        restaurantListener = null;
        runningFor = null;
        waiting = new ArrayList<>();
        main.removeCallbacksAndMessages(null);
    }

    private static void printWaiting(Context app) {
        for (DocumentSnapshot ticket : waiting) {
            String station = Station.of(ticket.getString("station"), null);
            String printerIp = stationPrinters.get(station);
            // A station without a printer only has its screen
            if (printerIp == null || printing.contains(ticket.getId())) continue;
            printing.add(ticket.getId());
            print(app, ticket, station, printerIp);
        }
    }

    private static void print(Context app, DocumentSnapshot snapshot, String station, String printerIp) {
        Order ticket = snapshot.toObject(Order.class);
        if (ticket == null || ticket.getOrderedItems() == null) {
            printing.remove(snapshot.getId());
            return;
        }
        String title = app.getString(R.string.ticket_print_table, ticket.getTableNr());
        String subtitle = app.getString(Station.label(station))
                + (ticket.getTimestamp() != null
                ? " · " + DateFormat.getTimeInstance(DateFormat.SHORT).format(ticket.getTimestamp()) : "");
        String xml = TicketPrinter.ticketXml(title, subtitle, ticket.getOrderedItems());
        new Thread(() -> {
            String error = null;
            try {
                EpsonFiscalPrinter.Result result = TicketPrinter.print(printerIp, xml);
                if (!result.success) error = result.message(app);
            } catch (Exception e) {
                error = EpsonFiscalPrinter.describe(app, e);
            }
            final String failure = error;
            main.post(() -> {
                if (failure == null) {
                    // Printed: the listener drops it once printed_at is set
                    snapshot.getReference().update("printed_at", FieldValue.serverTimestamp())
                            .addOnCompleteListener(t -> printing.remove(snapshot.getId()));
                    return;
                }
                AppLog.e("PrintHub", "Ticket not printed at " + station + ": " + failure);
                Toast.makeText(app, app.getString(R.string.ticket_print_failed,
                        app.getString(Station.label(station)), failure), Toast.LENGTH_LONG).show();
                // Out of paper or switched off: try again in a while
                main.postDelayed(() -> {
                    printing.remove(snapshot.getId());
                    printWaiting(app);
                }, RETRY_MS);
            });
        }).start();
    }
}
