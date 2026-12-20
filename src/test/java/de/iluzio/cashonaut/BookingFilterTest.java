package de.iluzio.cashonaut;

import java.awt.event.MouseEvent;
import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class BookingFilterTest extends PotFixture {
    private Entry booking(String amount, String party, String purpose, Map<String,String> details) {
        return new Entry(UUID.randomUUID(), Status.BOOKED, DATE, null, new BigDecimal(amount),
                "EUR", party, "DE2", purpose, "SEPA", "", details);
    }

    @Test void matchesAllTermsAcrossColumnsAndRecognizesAmountsIndependentlyOfLocale() throws Exception {
        var debit = booking("-10.40", "Bäckerei", "Frühstück", Map.of("Saldo", "10.85", "Bankfeld", "Intern"));
        var income = booking("10", "Bäckerei", "Gutschrift", Map.of());
        var other = booking("110.40", "Supermarkt", "Frühstück", Map.of());
        var ledger = empty.merge(fetch("100", debit, income, other));
        SwingUtilities.invokeAndWait(() -> {
            var panel = new LedgerPanel(ledger, () -> {});
            var history = panel.history;
            history.removeColumn(history.getColumn("Bankfeld"));
            for (String query : List.of("10,40", "10.4", "10,40€", "10.40EUR", "-10,40", "10.85", "10,85eur",
                    "BÄCK\tfrüh\u00a0INTERN\n10.4")) {
                panel.filter.setText(query);
                assertEquals(1, history.getRowCount(), query);
                var model = (EntriesTable) history.getModel();
                assertEquals(debit, model.rows.get(history.convertRowIndexToModel(0)), query);
            }
            for (String query : List.of("10", "10€", "10EUR", "+10.00")) {
                panel.filter.setText(query);
                assertEquals(1, history.getRowCount(), query);
                assertEquals("Gutschrift", history.getValueAt(0, history.getColumnModel().getColumnIndex("Verwendungszweck")));
            }
            panel.filter.setText("Bäckerei Supermarkt");
            assertEquals(0, history.getRowCount());
            panel.filter.setText(" \t\u00a0");
            assertEquals(3, history.getRowCount());
        });
    }

    @Test void preservesSelectionAndUsesFilteredRowForReceiptAndPotAssignment() throws Exception {
        var selected = booking("-10.4", "Ziel", "Einkauf", Map.of()).withReceipt("Ziel.png");
        var other = booking("-20", "Andere", "Test", Map.of()).withReceipt("Andere.png");
        var pending = entry("-30", "EUR", Status.PENDING);
        var ledger = pots.merge(fetch("100", selected, other, pending)).addTransfer(transfer(Pot.FREE, car, "42.50"));
        var saved = new AtomicReference<Ledger>();
        var receipt = new AtomicReference<String>();
        SwingUtilities.invokeAndWait(() -> {
            var panel = new LedgerPanel(ledger, () -> {}, saved::set, receipt::set);
            var table = panel.history;
            var model = (EntriesTable) table.getModel();
            panel.filter.setText("42,5EUR Auto");
            assertEquals(1, table.getRowCount());
            assertInstanceOf(Transfer.class, model.rows.get(table.convertRowIndexToModel(0)));
            panel.filter.setText("Ziel");
            assertEquals(1, table.getRowCount());
            table.setRowSelectionInterval(0, 0);
            int modelRow = table.convertRowIndexToModel(0);
            assertTrue(modelRow > 0);
            var menu = (JMenu) panel.menuFor(0).getComponent(0);
            menu.getItem(2).doClick();
            assertEquals(car, saved.get().assignments().get(selected.id()));
            int column = table.getColumnModel().getColumnIndex("Beleg");
            var cell = table.getCellRect(0, column, true);
            var click = new MouseEvent(table, MouseEvent.MOUSE_CLICKED, 0, 0, cell.x + 1, cell.y + 1,
                    1, false, MouseEvent.BUTTON1);
            for (var listener : table.getMouseListeners()) listener.mouseClicked(click);
            assertEquals("Ziel.png", receipt.get());
            panel.filter.setText("");
            assertEquals(4, table.getRowCount());
            assertEquals(modelRow, table.convertRowIndexToModel(table.getSelectedRow()));
            assertEquals(pending, model.rows.get(table.convertRowIndexToModel(0)));
        });
    }
}
