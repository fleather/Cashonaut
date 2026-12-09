package de.iluzio.cashonaut;

import java.awt.*;
import java.awt.event.MouseEvent;
import java.math.BigDecimal;
import java.util.*;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class BookingColumnLayoutTest extends PotFixture {
    private Entry booking(Map<String,String> details) {
        return new Entry(UUID.randomUUID(), Status.BOOKED, DATE, null, BigDecimal.TEN, "EUR",
                "Händler", "", "", "", "", details);
    }

    @Test void globalEditorCombinesFieldsAndAppliesChangesOnlyWhereTheColumnExists() throws Exception {
        var first = pots.merge(fetch("100", booking(Map.of("Saldo", "210"))));
        var second = new Ledger(UUID.randomUUID(), login.id(), new Account("two", "Zwei", "", Map.of()),
                false, List.of(booking(Map.of("Gebühr", "2"))));
        var catalog = EntriesTable.columnCatalog(new Archive(List.of(login), List.of(first, second)));
        assertTrue(catalog.keySet().containsAll(Set.of("core:POT", "core:STATUS", "bank:Saldo", "bank:Gebühr")));
        SwingUtilities.invokeAndWait(() -> {
            var editor = new BookingColumnEditor(BookingColumnLayout.DEFAULT, catalog);
            var layout = (BorderLayout) editor.getLayout();
            var scroll = (JScrollPane) layout.getLayoutComponent(BorderLayout.CENTER);
            var table = (JTable) scroll.getViewport().getView();
            var buttons = (JPanel) layout.getLayoutComponent(BorderLayout.SOUTH);
            var up = (JButton) buttons.getComponent(0);
            var down = (JButton) buttons.getComponent(1);
            assertEquals(BookingColumnLayout.DEFAULT, editor.result());
            assertFalse(up.isEnabled());
            down.doClick();
            assertEquals("Beleg", table.getValueAt(0, 1));
            up.doClick();
            assertEquals(BookingColumnLayout.DEFAULT, editor.result());
            down.doClick();
            int saldo = new ArrayList<>(catalog.keySet()).indexOf("bank:Saldo");
            table.setValueAt(false, saldo, 0);
            var configured = editor.result();
            for (var ledger : List.of(first, second)) {
                var history = new LedgerPanel(ledger, () -> {}).history;
                configured.apply(history);
                assertEquals("Beleg", history.getColumnName(0));
                assertEquals("Buchungsdatum", history.getColumnName(1));
                assertThrows(IllegalArgumentException.class, () -> history.getColumn("Saldo"));
                assertNotNull(history.getColumn(ledger == first ? "Topf" : "Status"));
                if (ledger == first) assertThrows(IllegalArgumentException.class, () -> history.getColumn("Gebühr"));
                else assertNotNull(history.getColumn("Gebühr"));
            }
            var future = empty.merge(fetch("100", booking(Map.of("Neu", "123"))));
            var history = new LedgerPanel(future, () -> {}).history;
            configured.apply(history);
            assertEquals("Neu", history.getColumnName(history.getColumnCount() - 1));
            var reopened = new BookingColumnEditor(configured, EntriesTable.columnCatalog(Archive.empty()));
            assertEquals(configured, reopened.result());
        });
    }

    @Test void sameNamedBankFieldAndReceiptKeepTheirOwnValuesAndClickTargets() throws Exception {
        var ledger = empty.merge(fetch("100", booking(Map.of("Beleg", "Banktext")).withReceipt("Bon.jpg")));
        var catalog = EntriesTable.columnCatalog(new Archive(List.of(login), List.of(ledger)));
        assertEquals("Beleg", catalog.get("core:RECEIPT"));
        assertEquals("Beleg (Bankfeld)", catalog.get("bank:Beleg"));
        SwingUtilities.invokeAndWait(() -> {
            var opened = new AtomicReference<String>();
            var history = new LedgerPanel(ledger, () -> {}, null, opened::set).history;
            new BookingColumnLayout(List.of("bank:Beleg", "core:AMOUNT", "core:RECEIPT"), Set.of("core:DATE")).apply(history);
            assertEquals("Banktext", history.getValueAt(0, 0));
            assertInstanceOf(BookingAmountRenderer.class, history.getCellRenderer(0, 1));
            for (int col : List.of(0, 2)) {
                var cell = (JLabel) history.prepareRenderer(history.getCellRenderer(0, col), 0, col);
                assertEquals(col == 2, cell.getIcon() != null);
                var rect = history.getCellRect(0, col, true);
                history.dispatchEvent(new MouseEvent(history, MouseEvent.MOUSE_CLICKED, 1, 0, rect.x+1, 1,
                        1, false, MouseEvent.BUTTON1));
                assertEquals(col == 2 ? "Bon.jpg" : null, opened.get());
            }
        });
    }
}
