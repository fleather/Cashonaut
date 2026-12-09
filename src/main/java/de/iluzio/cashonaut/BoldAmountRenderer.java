package de.iluzio.cashonaut;

import java.awt.*;
import javax.swing.*;
import javax.swing.table.DefaultTableCellRenderer;

class BoldAmountRenderer extends DefaultTableCellRenderer {
    BoldAmountRenderer() { putClientProperty("html.disable", true); }

    @Override public Component getTableCellRendererComponent(JTable table, Object value,
            boolean selected, boolean focus, int row, int column) {
        super.getTableCellRendererComponent(table, value, selected, focus, row, column);
        setFont(table.getFont().deriveFont(Font.BOLD));
        return this;
    }
}
