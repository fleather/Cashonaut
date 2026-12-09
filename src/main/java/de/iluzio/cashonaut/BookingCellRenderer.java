package de.iluzio.cashonaut;

import java.awt.*;
import javax.swing.*;
import javax.swing.table.DefaultTableCellRenderer;

class BookingCellRenderer extends DefaultTableCellRenderer {
    BookingCellRenderer() { putClientProperty("html.disable", true); }

    Font baseFont(JTable table) { return table.getFont(); }

    @Override public Component getTableCellRendererComponent(JTable table, Object value,
            boolean selected, boolean focus, int row, int column) {
        var model = (EntriesTable) table.getModel();
        var style = model.style(table.convertColumnIndexToModel(column));
        setForeground(style.foreground());
        setBackground(style.shaded() ? BookingColumnStyle.SHADE : null);
        super.getTableCellRendererComponent(table, value, selected, focus, row, column);
        setFont(style.font().apply(baseFont(table)));
        return this;
    }
}
