package com.ordrino.orderman;

import com.google.firebase.firestore.CollectionReference;
import com.google.firebase.firestore.FieldValue;
import com.google.firebase.firestore.Transaction;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Changes to a ticket the station has on paper already: units cancelled, units added, dishes
 * moved to another table. Each change becomes a print job (restaurants/{id}/printJobs), written in
 * the same transaction as the change, so the print hub prints a change slip at the station and
 * then deletes the job. A ticket not printed yet needs no slip: the hub prints its current state.
 *
 *   printJobs/{id}  {station, table, moved_to (table number or null),
 *                    lines: [{name, note, delta}], created_at}
 */
final class TicketChanges {

    static final String COLLECTION = "printJobs";

    private TicketChanges() {
    }

    /** True when the station already has the ticket on paper, so a change must be printed too. */
    static boolean needsSlip(Order ticket, String station, PaymentSettings settings) {
        return ticket != null && ticket.getPrintedAt() != null && settings.stationPrinters.containsKey(station);
    }

    /**
     * Adds a print job to the transaction. {@code lines} carry the change in their quantity:
     * negative = cancelled, positive = added (or moved, with {@code movedTo}).
     */
    static void add(Transaction transaction, CollectionReference printJobs, String station, int table,
                    Integer movedTo, List<OrderItem> lines) {
        List<Map<String, Object>> changed = new ArrayList<>();
        for (OrderItem line : lines) {
            Map<String, Object> entry = new HashMap<>();
            entry.put("name", line.getName());
            entry.put("note", line.getNote());
            entry.put("delta", line.getQuantity());
            changed.add(entry);
        }
        Map<String, Object> job = new HashMap<>();
        job.put("station", station);
        job.put("table", table);
        job.put("moved_to", movedTo);
        job.put("lines", changed);
        job.put("created_at", FieldValue.serverTimestamp());
        transaction.set(printJobs.document(), job);
    }

    /** One changed line as a copy of the bill line with the change as its quantity. */
    static OrderItem line(OrderItem item, int delta) {
        OrderItem changed = item.copy(delta, item.getStatus());
        changed.setNote(item.getNote());
        return changed;
    }
}
