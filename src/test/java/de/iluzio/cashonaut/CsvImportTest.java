package de.iluzio.cashonaut;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;
import javax.swing.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static de.iluzio.cashonaut.CsvImport.State.*;
import static org.junit.jupiter.api.Assertions.*;

class CsvImportTest extends PotFixture {
    private static final String HEADER = "Datum;Betrag;Gegenpartei;IBAN;Verwendungszweck;Status;Notiz\n";
    private static final String PURCHASE = "12.11.2026;-12,34;Laden;DE2;Kauf;Gebucht;Bon\n";
    private static final String OLDER = "11.11.2026;3,50;Firma;DE3;Test;Gebucht;\n";
    private static byte[] csv(String rows) { return (HEADER + rows).getBytes(StandardCharsets.UTF_8); }

    private static CsvProfile profile() throws Exception {
        var p = CsvSample.detect(csv(PURCHASE + OLDER));
        return new CsvProfile("Test", p.charset(), p.separator(), p.quote(), p.header(), p.first(),
                p.dateFormat(), p.decimal(), p.order(), p.headers(), p.fields());
    }

    private Entry bank(String purpose) {
        return new Entry(UUID.randomUUID(), Status.BOOKED, DATE, DATE, new BigDecimal("-12.34"), "EUR",
                "LADEN", "DE2", purpose, "Karte", "Ref1", Map.of("Saldo", "50"));
    }

    @Test void preservesMultiplicityAndEnrichesWithoutLosingAssignmentsOrReceipts(@TempDir Path dir) throws Exception {
        var profile = profile();
        var data = csv(PURCHASE + PURCHASE + OLDER);
        assertTrue(CsvImport.fits(data, profile));
        var pending = entry("-2", "EUR", Status.PENDING);
        var original = pots.merge(fetch("50", pending));
        var rows = CsvImport.read(data, profile, original);
        var additions = rows.stream().map(CsvImport.Row::entry).toList();
        var imported = CsvImport.append(original, rows, additions, profile.order());
        assertEquals(original.balance(), imported.balance());
        assertEquals(4, imported.entries().size());
        assertEquals(pending, BookingOrder.display(imported).getFirst());
        assertEquals(additions, BookingOrder.display(imported).subList(1, 4));
        var id = additions.get(1).id();
        imported = imported.assign(id, car).attachReceipt(id, "Bon.png");
        var store = new WorkbookStore(dir.resolve("Test.xlsx"));
        store.load();
        store.save(new Archive(List.of(login), List.of(imported)));
        var reopened = store.load().ledgers().getFirst();
        assertTrue(CsvImport.read(data, profile, reopened).stream().allMatch(row -> row.state() == KNOWN));
        var report = new Fetch(List.of(bank("Kauf")), false);
        var updated = reopened.merge(report);
        assertEquals(4, updated.entries().size());
        var matched = updated.entries().stream().filter(e -> e.id().equals(id)).findFirst().orElseThrow();
        assertEquals("Bon.png", matched.receipt());
        assertEquals("50", matched.details().get("Saldo"));
        assertEquals("Bon", matched.details().get("CSV · Notiz"));
        assertEquals(car, updated.assignments().get(id));
        assertEquals(updated, updated.merge(report));
        assertTrue(CsvImport.read(data, profile, updated).stream().allMatch(row -> row.state() == KNOWN));
    }

    @Test void reservesStrongMatchesAndRequiresExplicitDecisionForUncertainRows() throws Exception {
        var original = pots.merge(fetch("50", bank("Kauf")));
        var profile = profile();
        var data = csv(PURCHASE + PURCHASE + OLDER);
        assertEquals(List.of(KNOWN, NEW, NEW), CsvImport.read(data, profile, original).stream()
                .map(CsvImport.Row::state).toList());
        var rows = CsvImport.read(csv(OLDER + PURCHASE.replace("Kauf", "Andere")
                + PURCHASE.replace("Gebucht", "Vorgemerkt") + "kaputt\n"), profile, original);
        assertEquals(List.of(NEW, REVIEW, INVALID, INVALID), rows.stream().map(CsvImport.Row::state).toList());
        SwingUtilities.invokeAndWait(() -> {
            var panel = new CsvImportPanel(rows);
            assertThrows(IllegalArgumentException.class, panel::selected);
            panel.filter.setSelectedItem(REVIEW);
            assertEquals(1, panel.table.getRowCount());
            panel.table.setValueAt(CsvImportPanel.Action.SKIP, 0, 2);
            assertEquals(List.of(rows.getFirst().entry()), panel.selected());
            panel.filter.setSelectedItem(INVALID);
            assertFalse(panel.table.isCellEditable(0, 2));
            panel.filter.setSelectedIndex(0);
            assertEquals(4, panel.table.getRowCount());
        });
    }

    @Test void openingReviewEditorNeverAppliesPreviousDecision() throws Exception {
        var original = pots.merge(fetch("50", bank("Kauf")));
        var rows = CsvImport.read(csv(OLDER + PURCHASE.replace("Kauf", "Andere").repeat(3)), profile(), original);
        SwingUtilities.invokeAndWait(() -> {
            var panel = new CsvImportPanel(rows);
            panel.filter.setSelectedItem(REVIEW);
            var table = panel.table;
            var decisions = List.of(CsvImportPanel.Action.ADD, CsvImportPanel.Action.SKIP, CsvImportPanel.Action.ADD);
            for (int i = 0; i < decisions.size(); i++) {
                assertTrue(table.editCellAt(i, 2));
                var editor = (JComboBox<?>) table.getEditorComponent();
                assertEquals(CsvImportPanel.Action.CHECK, editor.getSelectedItem());
                assertTrue(table.getCellEditor().stopCellEditing());
                assertEquals(CsvImportPanel.Action.CHECK, table.getValueAt(i, 2));
                assertThrows(IllegalArgumentException.class, panel::selected);
                assertTrue(table.editCellAt(i, 2));
                ((JComboBox<?>) table.getEditorComponent()).setSelectedItem(decisions.get(i));
                assertEquals(decisions.get(i), table.getValueAt(i, 2));
            }
            assertEquals(List.of(rows.get(0).entry(), rows.get(1).entry(), rows.get(3).entry()), panel.selected());
        });
    }

    @Test void rejectsMismatchedHeadersAndBadValues() throws Exception {
        var profile = profile();
        var swapped = (HEADER.replace("Datum;Betrag", "Betrag;Datum") + PURCHASE).getBytes(StandardCharsets.UTF_8);
        assertFalse(CsvImport.fits(swapped, profile));
        assertThrows(IllegalArgumentException.class, () -> CsvImport.read(swapped, profile, empty));
        var data = csv(PURCHASE.replace("12.11", "31.11") + PURCHASE.replace("-12,34", "xx"));
        assertTrue(CsvImport.read(data, profile, empty).stream().allMatch(row -> row.state() == INVALID));
        assertSame(empty, CsvImport.append(empty, List.of(), List.of(), profile.order()));
    }

    @Test void ambiguousRefreshUsesDecisionOnceAndKeepsLocalIdentity() throws Exception {
        var profile = profile();
        var rows = CsvImport.read(csv(PURCHASE), profile, pots);
        var csv = rows.getFirst().entry();
        var ledger = CsvImport.append(pots, rows, List.of(csv), profile.order()).assign(csv.id(), car);
        var report = new Fetch(List.of(bank("Abweichender Text")), false);
        var separate = ledger.merge(report, (a, b) -> false);
        assertEquals(2, separate.entries().size());
        var combined = ledger.merge(report, (a, b) -> true);
        assertEquals(1, combined.entries().size());
        assertEquals(csv.id(), combined.entries().getFirst().id());
        assertEquals(car, combined.assignments().get(csv.id()));
        for (var result : List.of(separate, combined))
            assertEquals(result, result.merge(report, (a, b) -> fail("Erneute Rückfrage")));
    }

    @Test void fillsSameDayGapsAndAdaptsToOppositeBankDirection() throws Exception {
        var profile = profile();
        String newer = PURCHASE.replace("-12,34", "-20");
        String earlier = PURCHASE.replace("-12,34", "-4");
        var partial = CsvImport.read(csv(newer + earlier + OLDER), profile, empty);
        var ledger = CsvImport.append(empty, partial, partial.stream().map(CsvImport.Row::entry).toList(), profile.order());
        var full = CsvImport.read(csv(newer + PURCHASE + earlier + OLDER), profile, ledger);
        var filled = CsvImport.append(ledger, full, List.of(full.get(1).entry()), profile.order());
        var expected = List.of("-20", "-12.34", "-4", "3.5");
        assertEquals(expected, BookingOrder.display(filled).stream().map(m -> m.amount().toPlainString()).toList());
        var latest = new Entry(UUID.randomUUID(), Status.BOOKED, DATE.plusDays(1), null, BigDecimal.ONE,
                "EUR", "", "", "", "", "latest", Map.of());
        var refreshed = filled.merge(new Fetch(List.of(latest, bank("Kauf")), false));
        assertEquals(latest, BookingOrder.display(refreshed).getFirst());
        assertEquals(DATE.minusDays(1), BookingOrder.display(refreshed).getLast().booking());
    }
}
