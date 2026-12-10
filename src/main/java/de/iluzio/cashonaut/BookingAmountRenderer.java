package de.iluzio.cashonaut;

import java.awt.*;
import java.math.BigDecimal;
import java.text.NumberFormat;
import javax.swing.*;

final class BookingAmountRenderer extends BookingCellRenderer {
    private final NumberFormat format = NumberFormat.getNumberInstance();
    private final Font amountFont;

    private BookingAmountRenderer(JTable table) {
        Font tableFont = table.getFont();
        // Deriving a different family from a Swing composite font can retain its original face.
        amountFont = new Font(Font.MONOSPACED, Font.BOLD, tableFont.getSize())
                .deriveFont(tableFont.getSize2D());
        format.setGroupingUsed(true);
        format.setMinimumFractionDigits(2);
        format.setMaximumFractionDigits(2);
        setHorizontalAlignment(SwingConstants.RIGHT);
    }

    @Override Font baseFont(JTable table) { return amountFont; }

    static void install(JTable table, EntriesTable model) {
        var renderer = new BookingAmountRenderer(table);
        for (var column : java.util.Collections.list(table.getColumnModel().getColumns())) {
            if (model.isAmountColumn(column.getModelIndex())) column.setCellRenderer(renderer);
        }
    }

    @Override public Component getTableCellRendererComponent(JTable table, Object value,
            boolean selected, boolean focus, int row, int column) {
        super.getTableCellRendererComponent(table, value, selected, focus, row, column);
        if (value == null) return this;

        var model = (EntriesTable) table.getModel();
        Movement movement = model.rows.get(table.convertRowIndexToModel(row));
        boolean pending = movement instanceof Entry entry && entry.status() == Status.PENDING;
        if (pending) setForeground(Color.GRAY);
        BigDecimal amount;
        String unit = "";
        if (movement instanceof Transfer transfer) {
            amount = transfer.amount();
            if (!transfer.currency().isBlank()) unit = " " + transfer.currency();
        } else {
            try {
                amount = new BigDecimal(value.toString());
            } catch (NumberFormatException ex) {
                // Keep unrecognized bank detail text visible as supplied.
                return this;
            }
        }
        setText(format.format(amount) + unit);
        if (!pending)
            setForeground(amount.signum() < 0 ? Color.RED : model.style(table.convertColumnIndexToModel(column)).foreground());
        return this;
    }
}
