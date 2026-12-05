package com.ordrino.orderman;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FieldValue;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.ListenerRegistration;

import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * The one device that prints order tickets ("comande"): every new ticket (restaurants/{id}/
 * orderQueue with printed_at null) goes to its station's ticket printer, then gets printed_at.
 * One device does it, not each waiter's phone, so a ticket is printed even when the waiter's
 * phone is on mobile data. It runs in PrintHubService, so it keeps printing with the screen off.
 *
 * Each station prints one thing at a time, oldest first (new tickets and change slips mixed by
 * time), so a CANCEL slip never comes out before its order. When a printer fails (very often:
 * out of paper) the station waits and tries the same ticket again every 15 seconds; the tickets
 * behind it wait in order. A ticket the printer stopped in the middle of is printed again whole
 * with a REPRINT banner, so the kitchen doesn't make it twice.
 */
final class PrintHub {

    private static final long RETRY_MS = 15_000;

    /** One station's printer as the hub sees it, for the notification and the home screen. */
    static final class StationStatus {
        final String station;
        /** Why it doesn't print, in the app's language; null while it prints. */
        final String problem;
        final boolean paperOut;
        final boolean paperLow;
        /** Tickets and change slips not printed yet. */
        final int waiting;

        StationStatus(String station, String problem, boolean paperOut, boolean paperLow, int waiting) {
            this.station = station;
            this.problem = problem;
            this.paperOut = paperOut;
            this.paperLow = paperLow;
            this.waiting = waiting;
        }
    }

    private static ListenerRegistration ticketsListener;
    private static ListenerRegistration changesListener;
    private static ListenerRegistration restaurantListener;
    private static String runningFor;
    // Bumped on every stop: answers from printers that arrive later are ignored
    private static int generation;
    private static Map<String, String> stationPrinters = new HashMap<>();
    // The restaurant's printers were read at least once
    private static boolean stationsKnown;
    private static List<DocumentSnapshot> waiting = new ArrayList<>();
    // Change slips to print (TicketChanges)
    private static List<DocumentSnapshot> changes = new ArrayList<>();
    // Stations printing right now or waiting to try again
    private static final Set<String> busy = new HashSet<>();
    // Printed, but the listener may still list them for a moment (or while offline)
    private static final Set<String> done = new HashSet<>();
    // Tickets the printer stopped in the middle of: the next print says REPRINT
    private static final Set<String> cutOff = new HashSet<>();
    private static final Map<String, String> problems = new HashMap<>();
    private static final Set<String> paperOut = new HashSet<>();
    private static final Set<String> paperLow = new HashSet<>();
    private static final List<Runnable> watchers = new ArrayList<>();
    private static final Handler main = new Handler(Looper.getMainLooper());

    private PrintHub() {
    }

    /** Starts printing for this restaurant (stops first if it printed for another). Main thread. */
    static void start(Context context, String restaurantId) {
        Context app = context.getApplicationContext();
        if (restaurantId == null || restaurantId.equals(runningFor)) return;
        stop();
        runningFor = restaurantId;
        FirebaseFirestore db = FirebaseFirestore.getInstance();
        restaurantListener = db.collection("restaurants").document(restaurantId).addSnapshotListener((doc, e) -> {
            if (doc == null) return;
            stationPrinters = Printers.stationsFrom(doc.get("station_printers"));
            stationsKnown = true;
            // A station without a printer has nothing to report any more
            problems.keySet().retainAll(stationPrinters.keySet());
            paperOut.retainAll(stationPrinters.keySet());
            paperLow.retainAll(stationPrinters.keySet());
            printWaiting(app);
        });
        ticketsListener = db.collection("restaurants").document(restaurantId).collection("orderQueue")
                .whereEqualTo("printed_at", null)
                .addSnapshotListener((tickets, e) -> {
                    if (tickets == null) return;
                    waiting = new ArrayList<>(tickets.getDocuments());
                    forgetFinished();
                    printWaiting(app);
                });
        changesListener = db.collection("restaurants").document(restaurantId).collection(TicketChanges.COLLECTION)
                .orderBy("created_at")
                .addSnapshotListener((jobs, e) -> {
                    if (jobs == null) return;
                    changes = new ArrayList<>(jobs.getDocuments());
                    forgetFinished();
                    printWaiting(app);
                });
    }

    static void stop() {
        if (ticketsListener != null) ticketsListener.remove();
        if (changesListener != null) changesListener.remove();
        if (restaurantListener != null) restaurantListener.remove();
        ticketsListener = null;
        changesListener = null;
        restaurantListener = null;
        runningFor = null;
        generation++;
        waiting = new ArrayList<>();
        changes = new ArrayList<>();
        stationPrinters = new HashMap<>();
        stationsKnown = false;
        busy.clear();
        done.clear();
        problems.clear();
        paperOut.clear();
        paperLow.clear();
        main.removeCallbacksAndMessages(null);
        changed();
    }

    static boolean isRunning() {
        return runningFor != null;
    }

    /** The manager removed every ticket printer (maybe from another phone): nothing to do here. */
    static boolean hasNoPrinters() {
        return stationsKnown && stationPrinters.isEmpty();
    }

    /** Called on the main thread whenever a printer's state or the waiting tickets change. */
    static void watch(Runnable watcher) {
        if (!watchers.contains(watcher)) watchers.add(watcher);
    }

    static void unwatch(Runnable watcher) {
        watchers.remove(watcher);
    }

    /** Every station with a ticket printer, in a fixed order. */
    static List<StationStatus> status() {
        List<StationStatus> list = new ArrayList<>();
        for (String station : new TreeMap<>(stationPrinters).keySet()) {
            list.add(new StationStatus(station, problems.get(station), paperOut.contains(station),
                    paperLow.contains(station), queue(station).size()));
        }
        return list;
    }

    private static void changed() {
        for (Runnable watcher : new ArrayList<>(watchers)) watcher.run();
    }

    private static void forgetFinished() {
        Set<String> listed = new HashSet<>();
        for (DocumentSnapshot doc : waiting) listed.add(doc.getId());
        for (DocumentSnapshot doc : changes) listed.add(doc.getId());
        done.retainAll(listed);
        cutOff.retainAll(listed);
    }

    /** What one station still has to print, oldest first. */
    private static List<DocumentSnapshot> queue(String station) {
        List<DocumentSnapshot> list = new ArrayList<>();
        for (DocumentSnapshot doc : waiting) {
            if (!done.contains(doc.getId()) && station.equals(Station.of(doc.getString("station"), null))) list.add(doc);
        }
        for (DocumentSnapshot doc : changes) {
            if (!done.contains(doc.getId()) && station.equals(Station.of(doc.getString("station"), null))) list.add(doc);
        }
        // A time not set yet (written offline, server time pending) counts as just now
        long now = System.currentTimeMillis();
        list.sort((a, b) -> Long.compare(timeOf(a, now), timeOf(b, now)));
        return list;
    }

    private static long timeOf(DocumentSnapshot doc, long now) {
        Date when = isChange(doc) ? doc.getDate("created_at") : doc.getDate("timestamp");
        return when != null ? when.getTime() : now;
    }

    private static boolean isChange(DocumentSnapshot doc) {
        return TicketChanges.COLLECTION.equals(doc.getReference().getParent().getId());
    }

    private static void printWaiting(Context app) {
        for (Map.Entry<String, String> entry : stationPrinters.entrySet()) {
            String station = entry.getKey();
            if (busy.contains(station)) continue;
            List<DocumentSnapshot> queue = queue(station);
            if (queue.isEmpty()) continue;
            busy.add(station);
            DocumentSnapshot next = queue.get(0);
            if (isChange(next)) {
                printChange(app, next, station, entry.getValue());
            } else {
                print(app, next, station, entry.getValue());
            }
        }
        changed();
    }

    private static void printChange(Context app, DocumentSnapshot job, String station, String printerIp) {
        Long table = job.getLong("table");
        Long movedTo = job.getLong("moved_to");
        List<String> lines = new ArrayList<>();
        Object stored = job.get("lines");
        if (stored instanceof List) {
            for (Object entry : (List<?>) stored) {
                if (!(entry instanceof Map)) continue;
                Map<?, ?> line = (Map<?, ?>) entry;
                String name = String.valueOf(line.get("name"));
                Object note = line.get("note");
                if (note instanceof String && !((String) note).trim().isEmpty()) name += " (" + ((String) note).trim() + ")";
                int delta = line.get("delta") instanceof Number ? ((Number) line.get("delta")).intValue() : 0;
                if (movedTo != null) {
                    lines.add(app.getString(R.string.ticket_change_moved, movedTo.intValue(), Math.abs(delta), name));
                } else if (delta < 0) {
                    lines.add(app.getString(R.string.ticket_change_cancel, -delta, name));
                } else {
                    lines.add(app.getString(R.string.ticket_change_add, delta, name));
                }
            }
        }
        Date when = job.getDate("created_at");
        String subtitle = app.getString(Station.label(station))
                + (when != null ? " · " + DateFormat.getTimeInstance(DateFormat.SHORT).format(when) : "");
        // A slip cut off in the middle is simply printed again: the CHANGE banner is on top anyway
        String xml = TicketPrinter.changeXml(app.getString(R.string.ticket_change_banner),
                app.getString(R.string.ticket_print_table, table != null ? table.intValue() : 0), subtitle, lines);
        send(app, job.getId(), station, printerIp, xml,
                // Printed: the job is done
                () -> job.getReference().delete()
                        .addOnFailureListener(e -> AppLog.e("PrintHub", "Change slip printed but not cleared", e)));
    }

    private static void print(Context app, DocumentSnapshot snapshot, String station, String printerIp) {
        Order ticket;
        try {
            ticket = snapshot.toObject(Order.class);
        } catch (RuntimeException e) {
            // A ticket the app can't read must not stop the hub (it runs in the background)
            AppLog.e("PrintHub", "Unreadable ticket " + snapshot.getId(), e);
            ticket = null;
        }
        if (ticket == null || ticket.getOrderedItems() == null) {
            // Nothing printable: skip it instead of blocking the station
            done.add(snapshot.getId());
            busy.remove(station);
            main.post(() -> printWaiting(app));
            return;
        }
        String title = app.getString(R.string.ticket_print_table, ticket.getTableNr());
        String subtitle = app.getString(Station.label(station))
                + (ticket.getTimestamp() != null
                ? " · " + DateFormat.getTimeInstance(DateFormat.SHORT).format(ticket.getTimestamp()) : "");
        boolean reprint = cutOff.contains(snapshot.getId());
        String xml = TicketPrinter.ticketXml(reprint ? app.getString(R.string.ticket_reprint_banner) : null,
                reprint ? app.getString(R.string.ticket_reprint_note) : null, title, subtitle, ticket.getOrderedItems());
        send(app, snapshot.getId(), station, printerIp, xml,
                // Printed: the listener drops it once printed_at is set
                () -> snapshot.getReference().update("printed_at", FieldValue.serverTimestamp())
                        .addOnFailureListener(e -> AppLog.e("PrintHub", "Ticket printed but not marked", e)));
    }

    /** Prints in the background; {@code printed} runs on success, otherwise it is tried again later. */
    private static void send(Context app, String id, String station, String printerIp, String xml, Runnable printed) {
        int startedIn = generation;
        new Thread(() -> {
            EpsonFiscalPrinter.Result result = null;
            Exception failure = null;
            try {
                result = TicketPrinter.print(printerIp, xml);
            } catch (Exception e) {
                failure = e;
            }
            EpsonFiscalPrinter.Result answer = result;
            Exception error = failure;
            main.post(() -> {
                if (startedIn != generation) return; // stopped meanwhile
                if (answer != null && answer.success) {
                    done.add(id);
                    cutOff.remove(id);
                    problems.remove(station);
                    paperOut.remove(station);
                    if (answer.paperLow()) paperLow.add(station); else paperLow.remove(station);
                    busy.remove(station);
                    printed.run();
                    printWaiting(app);
                    return;
                }
                failed(app, id, station, answer, error);
            });
        }).start();
    }

    private static void failed(Context app, String id, String station, EpsonFiscalPrinter.Result answer, Exception error) {
        boolean firstFailure = !problems.containsKey(station);
        String reason;
        if (answer != null && answer.paperOut()) {
            reason = app.getString(R.string.printer_paper_out);
        } else if (answer != null && "EPTR_COVER_OPEN".equals(answer.code)) {
            reason = app.getString(R.string.printer_cover_open);
        } else if (answer != null) {
            reason = answer.message(app);
        } else {
            reason = EpsonFiscalPrinter.describe(app, error);
        }
        // The printer had the ticket and stopped (or may have): part of it can be on paper. Only the
        // first failure can cut one off; while the paper stays out nothing more comes out.
        boolean reachedPrinter = answer != null || error instanceof EpsonFiscalPrinter.NoAnswerException;
        if (firstFailure && reachedPrinter) cutOff.add(id);
        problems.put(station, reason);
        if (answer != null && answer.paperOut()) {
            paperOut.add(station);
            paperLow.remove(station);
        } else {
            paperOut.remove(station);
        }
        if (firstFailure) AppLog.e("PrintHub", "Ticket not printed at " + station + ": " + reason);
        changed();
        main.postDelayed(() -> {
            busy.remove(station);
            printWaiting(app);
        }, RETRY_MS);
    }
}
