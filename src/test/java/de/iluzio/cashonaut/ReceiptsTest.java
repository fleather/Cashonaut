package de.iluzio.cashonaut;

import java.awt.Rectangle;
import java.awt.event.MouseEvent;
import java.math.BigDecimal;
import java.nio.file.*;
import java.util.*;
import javax.swing.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class ReceiptsTest extends PotFixture {
    @TempDir Path dir;
    final ReceiptData data = new ReceiptData("MÜLLER Markt", DATE, new BigDecimal("42.850"), "eur", null);

    Entry booking(int days, String amount, String currency, String merchant, Status status) {
        return new Entry(UUID.randomUUID(), status, DATE.plusDays(days), null, new BigDecimal(amount), currency,
                merchant, "", "Kartenzahlung Müller", "", "", Map.of());
    }

    Archive state(Ledger... ledgers) { return new Archive(List.of(login), List.of(ledgers)); }

    @Test void ranksAllEligibleBookingsAcrossAccountsWithoutSelectingAmbiguities() {
        var sameDay = booking(0, "-42.85", "EUR", "Zahlungsdienst", Status.BOOKED);
        var weekLater = booking(7, "-42.8500", "EUR", "Muller-Markt", Status.BOOKED);
        var used = booking(1, "-42.85", "EUR", "", Status.BOOKED).withReceipt("vorhanden.png");
        Ledger first = pots.merge(fetch("100", sameDay, used,
                booking(-1, "-42.85", "EUR", "", Status.BOOKED), booking(8, "-42.85", "EUR", "", Status.BOOKED),
                booking(0, "42.85", "EUR", "", Status.BOOKED), booking(0, "-42.8501", "EUR", "", Status.BOOKED),
                booking(0, "-42.85", "USD", "", Status.BOOKED), booking(0, "-42.85", "EUR", "", Status.PENDING)))
                .addTransfer(new Transfer(UUID.randomUUID(), DATE, holiday, car, data.total(), "EUR", ""));
        var other = new Account("two", "Zweites Konto", "DE2", Map.of());
        Ledger second = new Ledger(UUID.randomUUID(), login.id(), other, true, List.of(weekLater));
        Ledger inactive = new Ledger(UUID.randomUUID(), login.id(), account, false, List.of(weekLater));
        var archive = state(first, second, inactive);
        var matches = Receipts.matches(archive, data);
        assertEquals(List.of(weekLater, sameDay), matches.stream().map(ReceiptMatch::entry).toList());
        assertEquals(second.id(), matches.getFirst().ref().ledgerId());
        assertTrue(Receipts.matches(archive, ReceiptData.EMPTY).isEmpty());

        Path path = dir.resolve("beleg.png");
        var model = new ReceiptImportTable(archive, List.of(path));
        model.ready(0, new ReceiptFile(path, "hash", "png"), data, "Erkannt");
        assertNull(model.rows.getFirst().selected);
        assertTrue(model.decisions().isEmpty());
        model.select(0, matches.getLast());
        assertEquals(matches.getLast().ref(), model.decisions().getFirst().booking());
        model.setValueAt("42,86", 0, 3);
        assertNull(model.rows.getFirst().selected);
        assertTrue(model.rows.getFirst().matches.isEmpty());
        model.searchAgain();
        assertTrue(model.decisions().isEmpty());
        assertEquals("Kein Treffer", model.getValueAt(0,7));
    }

    @Test void conflictsNeedExplicitResolutionAndExplicitSkipsSurviveSearch() {
        Entry entry = booking(0, "-42.85", "EUR", "", Status.BOOKED);
        var model = new ReceiptImportTable(state(empty.merge(fetch("100", entry))), List.of(dir.resolve("a.png"), dir.resolve("b.jpg")));
        for (int i = 0; i < 2; i++) {
            Path path = model.rows.get(i).path;
            model.ready(i, new ReceiptFile(path, "hash" + i, "png"), data, "Erkannt");
        }
        assertTrue(model.getValueAt(0,7).toString().contains("Konflikt"));
        assertTrue(model.getValueAt(1,7).toString().contains("Konflikt"));
        assertThrows(IllegalArgumentException.class, model::decisions);
        model.setValueAt(ImportChoice.ALONE, 1, 8);
        assertNotNull(model.decisions().getFirst().booking());
        assertNull(model.decisions().getLast().booking());
        model.setValueAt(ImportChoice.SKIP, 0, 8);
        model.searchAgain();
        assertEquals(1, model.decisions().size());
        model.setValueAt("32.13.26", 1, 2);
        assertThrows(IllegalArgumentException.class, model::decisions);
        model.setValueAt("", 1, 2);
        assertEquals(1, model.decisions().size());
    }

    @Test void persistsOnlySafeUniqueLinksOnBookedEntriesThroughRefreshAndReactivation() throws Exception {
        Entry booked = booking(1, "-42.85", "EUR", "Shop", Status.BOOKED);
        var linked = pots.merge(fetch("100", booked)).assign(booked.id(), holiday).attachReceipt(booked.id(), "Beleg.png");
        assertThrows(IllegalArgumentException.class, () -> linked.attachReceipt(booked.id(), "andere.png"));
        var repeated = linked.merge(fetch("100", booking(1, "-42.85", "EUR", "Shop", Status.BOOKED)));
        assertEquals(linked, repeated);
        var inactive = state(repeated).configure(login, List.of(account), Set.of());
        var store = new WorkbookStore(dir.resolve("Konten.xlsx"));
        store.load();
        store.save(inactive);
        var restored = new WorkbookStore(dir.resolve("Konten.xlsx")).load().configure(login, List.of(account), Set.of("key"));
        assertEquals(state(linked), restored);
        assertEquals("Beleg.png", restored.ledgers().getFirst().entries().getFirst().receipt());
        assertFalse(Files.exists(store.receiptDirectory()));
        assertThrows(java.io.IOException.class, () -> new ReceiptArchive(store.receiptDirectory()).resolve("Beleg.png"));
        assertThrows(IllegalArgumentException.class, () -> booking(0, "-1", "EUR", "", Status.PENDING).withReceipt("a.png"));
        for (String invalid : List.of("../a.png", "x/y.png", "/a.png", "C:\\b.png", ".png", "bild.exe"))
            assertThrows(IllegalArgumentException.class, () -> booked.withReceipt(invalid));
        Entry duplicate = booking(0, "-2", "EUR", "", Status.BOOKED).withReceipt("beleg.PNG");
        assertThrows(IllegalArgumentException.class, () -> state(linked, new Ledger(UUID.randomUUID(),
                login.id(), account, false, List.of(duplicate))));
    }

    @Test void historyOnlyOpensTheReceiptColumnOfLinkedRows() throws Exception {
        var linked = pots.merge(fetch("100", booking(0, "-42.85", "EUR", "", Status.BOOKED).withReceipt("Kauf.jpg"),
                booking(-1, "-3", "EUR", "", Status.PENDING))).addTransfer(transfer(holiday, car, "5"));
        SwingUtilities.invokeAndWait(() -> {
            List<String> opened = new ArrayList<>();
            var table = new LedgerPanel(linked, () -> {}, null, opened::add).history;
            int column = table.getColumn("Beleg").getModelIndex();
            assertNotNull(table.getValueAt(0, column));
            assertNotNull(((JLabel) table.prepareRenderer(table.getCellRenderer(0,column), 0,column)).getIcon());
            assertNull(table.getValueAt(1, column));
            assertNull(table.getValueAt(2, column));
            for (var point : List.of(new int[]{0, column}, new int[]{0, 0}, new int[]{1, column}, new int[]{2, column})) {
                Rectangle cell = table.getCellRect(point[0], point[1], true);
                table.dispatchEvent(new MouseEvent(table, MouseEvent.MOUSE_CLICKED, 1, 0, cell.x+1, cell.y+1,
                        1, false, MouseEvent.BUTTON1));
            }
            assertEquals(List.of("Kauf.jpg"), opened);
        });
    }

    @Test void migratesV2WithoutTreatingABankDetailAsAReceipt() throws Exception {
        Path path = dir.resolve("v2.xlsx");
        var store = new WorkbookStore(path);
        store.load();
        Entry original = entry("-42.85", "EUR", Status.BOOKED);
        Archive current = state(pots.merge(fetch("300", original)).assign(original.id(), car));
        store.save(current);
        try (var book = new XSSFWorkbook(Files.newInputStream(path))) {
            book.getSheetAt(0).getRow(0).getCell(0).setCellValue("Homebanking V2");
            var sheet = book.getSheetAt(1);
            // V2 has dynamic bank detail columns starting at index 17, including arbitrary names.
            sheet.getRow(sheet.getLastRowNum()).createCell(17).setCellValue("Vom Kreditinstitut");
            try (var out = Files.newOutputStream(path)) { book.write(out); }
        }
        byte[] before = Files.readAllBytes(path);
        var old = store.load();
        assertArrayEquals(before, Files.readAllBytes(path));
        var ledger = old.ledgers().getFirst();
        assertEquals("", ledger.entries().getFirst().receipt());
        assertEquals("Vom Kreditinstitut", ledger.entries().getFirst().details().get("Belegdatei"));
        assertEquals(current.ledgers().getFirst().assignments(), ledger.assignments());
        var updated = old.replace(ledger.attachReceipt(original.id(), "Neu.png"));
        store.save(updated);
        assertEquals(updated, store.load());
    }
}
