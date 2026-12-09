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
    private final Map<String,BookingColumnStyle> styles;
    private final JTable table;

    BookingColumnEditor(BookingColumnLayout layout, Map<String,String> catalog) {
        super(new BorderLayout(6, 6));
        initial = layout;
        titles = new LinkedHashMap<>(catalog);
        // Keep choices from other archives even when their bank fields are currently absent.
        for (String id : layout.order()) addSavedField(id);
        layout.hidden().stream().sorted().forEach(this::addSavedField);
        layout.styles().keySet().stream().sorted().forEach(this::addSavedField);
        initialOrder = layout.ordered(titles.keySet());
        ids = new ArrayList<>(initialOrder);
        hidden = new HashSet<>(layout.hidden());
        styles = new HashMap<>(layout.styles());
        add(new JLabel("Die Auswahl gilt für alle Konten. Jedes Konto zeigt seine verfügbaren Spalten."), BorderLayout.NORTH);
        var model = new AbstractTableModel() {
            private final List<String> headers = List.of("Sichtbar", "Spalte", "Schriftstil", "Graue Schrift", "Grauer Hintergrund");
            public int getRowCount() { return ids.size(); }
            public int getColumnCount() { return headers.size(); }
            public String getColumnName(int c) { return headers.get(c); }
            public Class<?> getColumnClass(int c) {
                return switch (c) {
                    case 1 -> String.class;
                    case 2 -> BookingColumnStyle.FontStyle.class;
                    default -> Boolean.class;
                };
            }
            public boolean isCellEditable(int r, int c) { return c != 1; }
            public Object getValueAt(int r, int c) {
                String id = ids.get(r);
                var style = styles.getOrDefault(id, BookingColumnStyle.DEFAULT);
                return switch (c) {
                    case 0 -> !hidden.contains(id);
                    case 1 -> titles.get(id);
                    case 2 -> style.font();
                    case 3 -> style.grayText();
                    case 4 -> style.shaded();
                    default -> throw new IndexOutOfBoundsException(c);
                };
            }
            public void setValueAt(Object value, int r, int c) {
                String id = ids.get(r);
                if (c == 0) {
                    if (Boolean.TRUE.equals(value)) hidden.remove(id);
                    else hidden.add(id);
                } else {
                    var old = styles.getOrDefault(id, BookingColumnStyle.DEFAULT);
                    var style = switch (c) {
                        case 2 -> new BookingColumnStyle((BookingColumnStyle.FontStyle) value, old.grayText(), old.shaded());
                        case 3 -> new BookingColumnStyle(old.font(), Boolean.TRUE.equals(value), old.shaded());
                        case 4 -> new BookingColumnStyle(old.font(), old.grayText(), Boolean.TRUE.equals(value));
                        default -> throw new IllegalArgumentException("Spalte ist nicht editierbar.");
                    };
                    if (style.equals(BookingColumnStyle.DEFAULT)) styles.remove(id);
                    else styles.put(id, style);
                }
                fireTableCellUpdated(r, c);
            }
        };
        table = new JTable(model);
        table.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.getTableHeader().setReorderingAllowed(false);
        table.getColumnModel().getColumn(0).setMaxWidth(75);
        table.getColumnModel().getColumn(1).setPreferredWidth(210);
        table.getColumnModel().getColumn(3).setPreferredWidth(95);
        table.getColumnModel().getColumn(4).setPreferredWidth(135);
        table.setDefaultEditor(BookingColumnStyle.FontStyle.class,
                new DefaultCellEditor(new JComboBox<>(BookingColumnStyle.FontStyle.values())));
        TableWidths.COLUMN_EDITOR.track(table);
        var text = new DefaultTableCellRenderer();
        text.putClientProperty("html.disable", true);
        table.setDefaultRenderer(String.class, text);
        table.setPreferredScrollableViewportSize(new Dimension(620, table.getRowHeight() * 12));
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
        return new BookingColumnLayout(ids.equals(initialOrder) ? initial.order() : ids, hidden, styles);
    }
}
