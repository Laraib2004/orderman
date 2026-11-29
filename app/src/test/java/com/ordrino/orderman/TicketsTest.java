package com.ordrino.orderman;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;

public class TicketsTest {

    private static OrderItem line(String dish, int quantity, String note) {
        OrderItem item = new OrderItem(dish, dish, 10.0, quantity, "Main Course", "Food", "New");
        item.setNote(note);
        item.setStation(Station.KITCHEN);
        return item;
    }

    private static Order ticket(OrderItem... items) {
        List<OrderItem> list = new ArrayList<>();
        for (OrderItem item : items) list.add(item);
        return Tickets.newTicket(1, Station.KITCHEN, list, "New", new Date());
    }

    @Test
    public void sameDishWithAndWithoutNoteAreSeparateLines() {
        String plain = Tickets.billLineId("pasta", null);
        String lactose = Tickets.billLineId("pasta", "Lactose intolerant");
        assertEquals("pasta", plain);
        assertNotEquals(plain, lactose);
        // Same note typed differently is still the same line
        assertEquals(lactose, Tickets.billLineId("pasta", "  lactose intolerant "));
    }

    @Test
    public void cancellingTakesOnlyFromTheMatchingNote() {
        OrderItem plain = line("pasta", 2, null);
        OrderItem lactose = line("pasta", 1, "Lactose intolerant");
        Order ticket = ticket(plain, lactose);

        assertEquals(1, Tickets.take(ticket, line("pasta", 1, "Lactose intolerant").lineKey(), 5));
        assertEquals(1, ticket.getOrderedItems().size());
        assertEquals(2, ticket.getOrderedItems().get(0).getQuantity());
        assertEquals(20.0, ticket.getTotalPrice(), 0.0);
    }

    @Test
    public void addingFindsTheSameLineOnly() {
        Order ticket = ticket(line("pasta", 1, null));
        assertTrue(Tickets.add(ticket, line("pasta", 1, null).lineKey(), 2));
        assertEquals(3, ticket.getOrderedItems().get(0).getQuantity());
        assertFalse(Tickets.add(ticket, line("pasta", 1, "No onion").lineKey(), 1));
    }

    @Test
    public void copiesKeepMenuItemNoteAndStation() {
        OrderItem original = line("pasta", 3, "Gluten free");
        original.setId("pasta~abc");
        OrderItem copy = original.copy(1, "Paid");
        assertEquals("pasta", copy.getMenuItemId());
        assertEquals("pasta~abc", copy.getId());
        assertEquals("Gluten free", copy.getNote());
        assertEquals(Station.KITCHEN, copy.getStation());
        assertEquals(1, copy.getQuantity());
    }

    @Test
    public void olderItemsGetAStationFromTheirType() {
        assertEquals(Station.BAR, Station.of(null, "Drink"));
        assertEquals(Station.KITCHEN, Station.of(null, "Food"));
        assertEquals(Station.PIZZERIA, Station.of(Station.PIZZERIA, "Food"));
        assertEquals(Station.PIZZERIA, Station.ofRole("pizzeria_preparer"));
        assertEquals(null, Station.ofRole("waiter"));
    }
}
