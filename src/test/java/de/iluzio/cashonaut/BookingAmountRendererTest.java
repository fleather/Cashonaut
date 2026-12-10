package de.iluzio.cashonaut;

import com.formdev.flatlaf.util.FontUtils;
import java.awt.Color;
import java.awt.Font;
import java.awt.GraphicsEnvironment;
import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import javax.swing.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class BookingAmountRendererTest extends PotFixture {
    @Test void compositeDesktopFontDoesNotOverrideTheAmountFont() throws Exception {
        var booking = entry("-1234.56", "EUR", Status.BOOKED);
        SwingUtilities.invokeAndWait(() -> {
            var table = new LedgerPanel(empty.merge(fetch("100", booking)), () -> {}).history;
            var physical = GraphicsEnvironment.getLocalGraphicsEnvironment().getAllFonts()[0];
            var desktopFont = FontUtils.getCompositeFont(physical.getFamily(), Font.PLAIN, 15).deriveFont(15.5f);
            table.setFont(desktopFont);
            BookingAmountRenderer.install(table, (EntriesTable) table.getModel());
            var label = cell(table, 0, "Betrag");
            var font = label.getFont();
            assertEquals(Font.MONOSPACED, font.getFamily());
            assertEquals(desktopFont.getSize2D(), font.getSize2D());
            var metrics = label.getFontMetrics(font);
            assertEquals(metrics.charWidth('1'), metrics.charWidth('.'));
            assertEquals(metrics.charWidth('1'), metrics.charWidth('W'));
        });
    }

    @Test void formatsBookingTransferAndBankDetailAmountsInTheCurrentLocale() throws Exception {
        var details = Map.of("Saldo", "12000.3", "Originalbetrag", "-9999.999", "Gebühr", "-0.00",
                "Gegenkonto Limit", "5000", "Provision", "1234.56", "Provision Währung", "EUR",
                "Gegenkonto Nummer", "001234");
        var entry = new Entry(UUID.randomUUID(), Status.BOOKED, DATE, null, new BigDecimal("-1234.567"),
                "EUR", "", "", "", "", "", details);
        var ledger = pots.merge(fetch("100", entry)).addTransfer(transfer(Pot.FREE, car, "1200.5"));
        SwingUtilities.invokeAndWait(() -> {
            var previous = Locale.getDefault(Locale.Category.FORMAT);
            try {
                Locale.setDefault(Locale.Category.FORMAT, Locale.GERMANY);
                var table = new LedgerPanel(ledger, () -> {}).history;
                table.moveColumn(table.getColumn("Betrag").getModelIndex(), 0);
                assertAmount(table, 0, "Betrag", "-1.234,57", Color.RED);
                assertAmount(table, 0, "Saldo", "12.000,30", Color.BLACK);
                assertAmount(table, 0, "Originalbetrag", "-10.000,00", Color.RED);
                assertAmount(table, 0, "Gebühr", "0,00", Color.BLACK);
                assertAmount(table, 0, "Gegenkonto Limit", "5.000,00", Color.BLACK);
                assertAmount(table, 0, "Provision", "1.234,56", Color.BLACK);
                assertAmount(table, 1, "Topfbetrag", "1.200,50 EUR", Color.BLACK);
                assertEquals("", cell(table, 1, "Saldo").getText());
                assertEquals("001234", cell(table, 0, "Gegenkonto Nummer").getText());
                assertEquals(SwingConstants.LEADING, cell(table, 0, "Provision Währung").getHorizontalAlignment());
                table.setRowSelectionInterval(0, 0);
                assertAmount(table, 0, "Betrag", "-1.234,57", Color.RED);
                assertAmount(table, 0, "Saldo", "12.000,30", Color.BLACK);

                Locale.setDefault(Locale.Category.FORMAT, Locale.US);
                var plain = new LedgerPanel(empty.merge(fetch("100", entry)), () -> {}).history;
                assertAmount(plain, 0, "Betrag", "-1,234.57", Color.RED);
                assertAmount(plain, 0, "Saldo", "12,000.30", Color.BLACK);
            } finally {
                Locale.setDefault(Locale.Category.FORMAT, previous);
            }
        });
    }

    @Test void pendingAmountColumnsUseTheSameGrayRegardlessOfSign() throws Exception {
        var pending = new Entry(UUID.randomUUID(), Status.PENDING, DATE, null, new BigDecimal("-3.45"),
                "EUR", "Händler", "", "", "", "", Map.of("Saldo", "50", "Gebühr", "0"));
        var booked = entry("-2", "EUR", Status.BOOKED);
        SwingUtilities.invokeAndWait(() -> {
            var table = new LedgerPanel(empty.merge(fetch("100", booked, pending)), () -> {}).history;
            assertEquals(Color.GRAY, cell(table, 0, "Gegenpartei").getForeground());
            for (String column : List.of("Betrag", "Saldo", "Gebühr"))
                assertEquals(Color.GRAY, cell(table, 0, column).getForeground(), column);
            table.setRowSelectionInterval(0, 0);
            assertEquals(Color.GRAY, cell(table, 0, "Betrag").getForeground());
            assertEquals(Color.RED, cell(table, 1, "Betrag").getForeground());
        });
    }

    private static JLabel cell(JTable table, int row, String name) {
        int col = table.getColumnModel().getColumnIndex(name);
        return (JLabel) table.prepareRenderer(table.getCellRenderer(row, col), row, col);
    }

    private static void assertAmount(JTable table, int row, String name, String expected, Color color) {
        var label = cell(table, row, name);
        assertEquals(expected, label.getText(), name);
        assertEquals(color, label.getForeground(), name);
        assertEquals(SwingConstants.RIGHT, label.getHorizontalAlignment(), name);
        assertEquals(Font.MONOSPACED, label.getFont().getFamily(), name);
        assertTrue(label.getFont().isBold(), name);
    }
}
