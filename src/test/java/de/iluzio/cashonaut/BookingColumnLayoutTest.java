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

    @Test void independentlyStylesBookingColumnsAndKeepsSelectionAndAmountFormatting() throws Exception {
        var ledger = empty.merge(fetch("100", booking(Map.of("Saldo", "210.5"))));
        var catalog = EntriesTable.columnCatalog(new Archive(List.of(login), List.of(ledger)));
        SwingUtilities.invokeAndWait(() -> {
            var editor = new BookingColumnEditor(BookingColumnLayout.DEFAULT, catalog);
            var scroll = (JScrollPane) ((BorderLayout) editor.getLayout()).getLayoutComponent(BorderLayout.CENTER);
            var settings = (JTable) scroll.getViewport().getView();
            var ids = List.copyOf(catalog.keySet());
            int amount = ids.indexOf("core:AMOUNT"), saldo = ids.indexOf("bank:Saldo"), party = ids.indexOf("core:PARTY");
            assertTrue(settings.editCellAt(amount, 2));
            ((JComboBox<?>) settings.getEditorComponent()).setSelectedItem(BookingColumnStyle.FontStyle.NORMAL);
            settings.setValueAt(BookingColumnStyle.FontStyle.ITALIC, saldo, 2);
            settings.setValueAt(true, saldo, 3);
            settings.setValueAt(true, saldo, 4);
            settings.setValueAt(BookingColumnStyle.FontStyle.BOLD, party, 2);
            settings.setValueAt(true, party, 4);
            var layout = editor.result();
            assertTrue(layout.order().isEmpty());
            assertEquals(layout, new BookingColumnEditor(layout, EntriesTable.columnCatalog(Archive.empty())).result());
            var history = new LedgerPanel(ledger, () -> {}).history;
            layout.apply(history);
            history.moveColumn(history.getColumnModel().getColumnIndex("Saldo"), 0);
            var balance = rendered(history, "Saldo");
            assertEquals(Font.ITALIC, balance.getFont().getStyle());
            assertEquals(Font.MONOSPACED, balance.getFont().getFamily());
            assertEquals(Color.GRAY, balance.getForeground());
            assertEquals(BookingColumnStyle.SHADE, balance.getBackground());
            assertEquals(SwingConstants.RIGHT, balance.getHorizontalAlignment());
            var value = rendered(history, "Betrag");
            assertEquals(Font.PLAIN, value.getFont().getStyle());
            assertEquals(Font.MONOSPACED, value.getFont().getFamily());
            assertEquals(Color.BLACK, value.getForeground());
            assertNotEquals(BookingColumnStyle.SHADE, value.getBackground());
            assertTrue(rendered(history, "Gegenpartei").getFont().isBold());
            assertEquals(BookingColumnStyle.SHADE, rendered(history, "Gegenpartei").getBackground());
            assertNotEquals(BookingColumnStyle.SHADE, rendered(history, "Verwendungszweck").getBackground());
            history.setRowSelectionInterval(0, 0);
            assertEquals(history.getSelectionBackground(), rendered(history, "Saldo").getBackground());
            BookingColumnLayout.DEFAULT.apply(history);
            assertTrue(rendered(history, "Saldo").getFont().isBold());
        });
    }

    private static JLabel rendered(JTable table, String name) {
        int c = table.getColumnModel().getColumnIndex(name);
        return (JLabel) table.prepareRenderer(table.getCellRenderer(0, c), 0, c);
    }
}
