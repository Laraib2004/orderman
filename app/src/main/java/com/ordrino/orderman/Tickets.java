package com.ordrino.orderman;

import com.google.firebase.firestore.CollectionReference;
import com.google.firebase.firestore.DocumentReference;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.Transaction;

import java.util.Date;
import java.util.List;
import java.util.Map;

/**
 * Kitchen / bar / pizzeria tickets (restaurants/{id}/orderQueue).
 *
 * A table has at most one open ticket per station, remembered in tables/{id}.activeTickets
 * ({station: ticketId}). Tables from older app versions only have activeOrderQueueId, one ticket
 * for everything, which is still used as a fallback.
 */
final class Tickets {

    static final String ACTIVE_TICKETS = "activeTickets";
    static final String LEGACY_ACTIVE_TICKET = "activeOrderQueueId";

    private Tickets() {
    }

    /** Field path for a table update, e.g. "activeTickets.bar". */
    static String activeField(String station) {
        return ACTIVE_TICKETS + "." + station;
    }

    /** The table's open ticket for this station, or null. */
    static DocumentReference activeRef(DocumentSnapshot table, String station, CollectionReference queue) {
        if (table == null || !table.exists()) return null;
        Object tickets = table.get(ACTIVE_TICKETS);
        if (tickets instanceof Map) {
            Object id = ((Map<?, ?>) tickets).get(station);
            if (id instanceof String && !((String) id).isEmpty()) return queue.document((String) id);
        }
        String legacy = table.getString(LEGACY_ACTIVE_TICKET);
        return legacy == null || legacy.isEmpty() ? null : queue.document(legacy);
    }

    /** The ticket behind a snapshot, or null if it is gone or already served. */
    static Order openTicketOf(DocumentSnapshot snapshot) {
        if (snapshot == null || !snapshot.exists()) return null;
        Order ticket = snapshot.toObject(Order.class);
        if (ticket == null || ticket.getOrderedItems() == null || "Served".equals(ticket.getStatus())) return null;
        return ticket;
    }

    /**
     * Takes up to {@code quantity} units of one bill line (same dish, same note) off a ticket,
     * in memory, and returns how many were taken; 0 if the ticket doesn't have that line.
     */
    static int take(Order ticket, String lineKey, int quantity) {
        List<OrderItem> items = ticket.getOrderedItems();
        for (int i = 0; i < items.size(); i++) {
            OrderItem item = items.get(i);
            if (lineKey.equals(item.lineKey())) {
                int taken = Math.min(quantity, item.getQuantity());
                if (item.getQuantity() - taken <= 0) items.remove(i);
                else item.setQuantity(item.getQuantity() - taken);
                ticket.setTotalPrice(Money.round(ticket.getTotalPrice() - taken * item.getPrice()));
                return taken;
            }
        }
        return 0;
    }

    /** Adds units to a matching line of the ticket; false if the ticket has no such line. */
    static boolean add(Order ticket, String lineKey, int quantity) {
        for (OrderItem item : ticket.getOrderedItems()) {
            if (lineKey.equals(item.lineKey())) {
                item.setQuantity(item.getQuantity() + quantity);
                ticket.setTotalPrice(Money.round(ticket.getTotalPrice() + quantity * item.getPrice()));
                return true;
            }
        }
        return false;
    }

    /** Saves a changed ticket; a ticket with nothing left on it disappears from the screens. */
    static void write(Transaction transaction, DocumentReference ref, Order ticket) {
        if (ticket.getOrderedItems().isEmpty()) {
            transaction.delete(ref);
        } else {
            transaction.update(ref, "orderedItems", ticket.getOrderedItems(),
                    "totalPrice", Money.round(ticket.getTotalPrice()));
        }
    }

    static Order newTicket(int tableNr, String station, List<OrderItem> items, String status, Date timestamp) {
        Order ticket = new Order();
        ticket.setTableNr(tableNr);
        ticket.setStation(station);
        ticket.setOrderedItems(items);
        ticket.setStatus(status);
        ticket.setTimestamp(timestamp);
        double total = 0.0;
        for (OrderItem item : items) total += item.getQuantity() * item.getPrice();
        ticket.setTotalPrice(Money.round(total));
        return ticket;
    }

    /**
     * Document id of a bill line: the menu item id, or menu item id + note hash, so
     * "Pasta" and "Pasta - lactose intolerant" are two lines.
     */
    static String billLineId(String menuItemId, String note) {
        if (note == null || note.trim().isEmpty()) return menuItemId;
        return menuItemId + "~" + Integer.toHexString(note.trim().toLowerCase().hashCode());
    }
}
