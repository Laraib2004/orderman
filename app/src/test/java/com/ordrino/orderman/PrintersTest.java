package com.ordrino.orderman;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class PrintersTest {

    private static Map<String, Object> printer(String id, String name, String ip) {
        Map<String, Object> map = new HashMap<>();
        map.put("id", id);
        map.put("name", name);
        map.put("ip", ip);
        return map;
    }

    @Test
    public void severalFiscalPrintersAreReadInOrder() {
        List<Printers.Fiscal> printers = Printers.fiscalFrom(Arrays.asList(
                printer("a", "Cassa 1", "192.168.1.50"),
                printer("b", "", " 192.168.1.51 "),
                printer("c", "No address", "")), "192.168.1.99");
        assertEquals(2, printers.size()); // one without an address is left out
        assertEquals("Cassa 1", Printers.label(printers.get(0)));
        assertEquals("192.168.1.51", Printers.label(printers.get(1))); // no name: its address
        assertEquals("b", Printers.byId(printers, "b").id);
        assertNull(Printers.byId(printers, "gone"));
    }

    @Test
    public void restaurantsFromBeforeTheListHaveOnePrinter() {
        List<Printers.Fiscal> printers = Printers.fiscalFrom(null, "192.168.1.50");
        assertEquals(1, printers.size());
        assertEquals(Printers.LEGACY_ID, printers.get(0).id);
        assertEquals("192.168.1.50", printers.get(0).ip);
        assertTrue(Printers.fiscalFrom(null, "").isEmpty());
    }

    @Test
    public void stationPrintersSkipEmptyAddresses() {
        Map<String, Object> stored = new HashMap<>();
        stored.put(Station.KITCHEN, "192.168.1.60");
        stored.put(Station.BAR, "");
        Map<String, String> stations = Printers.stationsFrom(stored);
        assertEquals("192.168.1.60", stations.get(Station.KITCHEN));
        assertFalse(stations.containsKey(Station.BAR));
        assertTrue(Printers.stationsFrom(null).isEmpty());
    }

    @Test
    public void changeSlipStandsOutAndListsEachChange() {
        String xml = TicketPrinter.changeXml("VARIAZIONE", "TAVOLO 5", "Cucina · 20:31",
                Arrays.asList("ANNULLA 1 x Gulasch", "SPOSTA al tavolo 6: 2 x Spritz (senza ghiaccio)"));
        assertTrue(xml.contains("<text reverse=\"true\" width=\"2\" height=\"2\" em=\"true\"> VARIAZIONE &#10;</text>"));
        assertTrue(xml.contains(">TAVOLO 5&#10;</text>"));
        assertTrue(xml.contains(">ANNULLA 1 x Gulasch&#10;</text>"));
        assertTrue(xml.contains(">SPOSTA al tavolo 6: 2 x Spritz (senza ghiaccio)&#10;</text>"));
        assertTrue(xml.endsWith("<cut type=\"feed\"/></epos-print>"));
    }

    @Test
    public void noChangeSlipWithoutPaperOrPrinter() {
        Order printed = new Order();
        printed.setPrintedAt(new java.util.Date());
        // The restaurant has no ticket printers
        assertFalse(TicketChanges.needsSlip(printed, Station.KITCHEN, PaymentSettings.defaults()));
        assertFalse(TicketChanges.needsSlip(null, Station.KITCHEN, PaymentSettings.defaults()));
    }

    @Test
    public void ticketShowsTableDishesAndNotes() {
        OrderItem spritz = new OrderItem("m1", "Spritz", 6, 2, "Drink", "Drink", "New");
        spritz.setNote("senza ghiaccio");
        OrderItem pizza = new OrderItem("m2", "Pizza <Diavola> & co", 11, 1, "Main", "Food", "New");
        String xml = TicketPrinter.ticketXml("TAVOLO 5", "Bar · 20:15", Arrays.asList(spritz, pizza));
        assertTrue(xml.startsWith("<epos-print xmlns=\"http://www.epson-pos.com/schemas/2011/03/epos-print\">"));
        assertTrue(xml.contains(">TAVOLO 5&#10;</text>"));
        assertTrue(xml.contains(">2 x Spritz&#10;</text>"));
        assertTrue(xml.contains("&gt; senza ghiaccio&#10;"));
        assertTrue(xml.contains("1 x Pizza &lt;Diavola&gt; &amp; co"));
        assertTrue(xml.endsWith("<cut type=\"feed\"/></epos-print>"));
        assertFalse(xml.contains("reverse=\"true\""));
    }

    @Test
    public void reprintAfterPaperOutIsMarked() {
        OrderItem gulasch = new OrderItem("m1", "Gulasch", 14, 1, "Main", "Food", "New");
        String xml = TicketPrinter.ticketXml("RISTAMPA", "La stampa precedente si è interrotta",
                "TAVOLO 5", "Cucina · 20:15", Arrays.asList(gulasch));
        assertTrue(xml.contains("<text reverse=\"true\" width=\"2\" height=\"2\" em=\"true\"> RISTAMPA &#10;</text>"));
        assertTrue(xml.indexOf("RISTAMPA") < xml.indexOf("TAVOLO 5"));
        assertTrue(xml.contains(">1 x Gulasch&#10;</text>"));
    }
}
