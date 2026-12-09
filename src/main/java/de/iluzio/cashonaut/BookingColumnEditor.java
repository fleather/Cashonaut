package de.iluzio.cashonaut;

import java.awt.*;
import java.util.*;
import java.util.List;
import javax.swing.*;
import javax.swing.table.*;

final class BookingColumnEditor extends JPanel {
    private final BookingColumnLayout initial;
    private final Map<String,String> titles;
    private final List<String> initialOrder;
    private final List<String> ids;
    private final Set<String> hidden;
    private final JTable table;

    BookingColumnEditor(BookingColumnLayout layout, Map<String,String> catalog) {
        super(new BorderLayout(6, 6));
        initial = layout;
        titles = new LinkedHashMap<>(catalog);
        // Keep choices from other archives even when their bank fields are currently absent.
        for (String id : layout.order()) addSavedField(id);
        layout.hidden().stream().sorted().forEach(this::addSavedField);
        initialOrder = layout.ordered(titles.keySet());
        ids = new ArrayList<>(initialOrder);
        hidden = new HashSet<>(layout.hidden());
        add(new JLabel("Die Auswahl gilt für alle Konten. Jedes Konto zeigt seine verfügbaren Spalten."), BorderLayout.NORTH);
        var model = new AbstractTableModel() {
            public int getRowCount() { return ids.size(); }
            public int getColumnCount() { return 2; }
            public String getColumnName(int c) { return c == 0 ? "Sichtbar" : "Spalte"; }
            public Class<?> getColumnClass(int c) { return c == 0 ? Boolean.class : String.class; }
            public boolean isCellEditable(int r, int c) { return c == 0; }
            public Object getValueAt(int r, int c) { return c == 0 ? !hidden.contains(ids.get(r)) : titles.get(ids.get(r)); }
            public void setValueAt(Object value, int r, int c) {
                if (Boolean.TRUE.equals(value)) hidden.remove(ids.get(r));
                else hidden.add(ids.get(r));
                fireTableCellUpdated(r, c);
            }
        };
        table = new JTable(model);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.getTableHeader().setReorderingAllowed(false);
        table.getColumnModel().getColumn(0).setMaxWidth(75);
        TableWidths.COLUMN_EDITOR.track(table);
        var text = new DefaultTableCellRenderer();
        text.putClientProperty("html.disable", true);
        table.setDefaultRenderer(String.class, text);
        table.setPreferredScrollableViewportSize(new Dimension(420, table.getRowHeight() * 12));
        add(new JScrollPane(table));
        var buttons = new JPanel(new FlowLayout(FlowLayout.LEADING));
        var up = new JButton("Nach oben");
        var down = new JButton("Nach unten");
        buttons.add(up);
        buttons.add(down);
        add(buttons, BorderLayout.SOUTH);
        table.getSelectionModel().addListSelectionListener(e -> {
            int row = table.getSelectedRow();
            up.setEnabled(row > 0);
            down.setEnabled(row >= 0 && row + 1 < ids.size());
        });
        up.addActionListener(e -> move(-1));
        down.addActionListener(e -> move(1));
        table.setRowSelectionInterval(0, 0);
    }

    private void addSavedField(String id) {
        if (id.startsWith("bank:")) titles.putIfAbsent(id, id.substring(5) + " (Bankfeld)");
    }

    private void move(int delta) {
        if (table.isEditing()) table.getCellEditor().stopCellEditing();
        int from = table.getSelectedRow();
        int to = from + delta;
        Collections.swap(ids, from, to);
        ((AbstractTableModel) table.getModel()).fireTableRowsUpdated(Math.min(from, to), Math.max(from, to));
        table.setRowSelectionInterval(to, to);
        table.scrollRectToVisible(table.getCellRect(to, 1, true));
    }

    BookingColumnLayout result() {
        if (table.isEditing()) table.getCellEditor().stopCellEditing();
        if (ids.equals(initialOrder) && hidden.equals(initial.hidden())) return initial;
        return new BookingColumnLayout(ids, hidden);
    }
}
