package de.iluzio.cashonaut;

import java.awt.*;
import java.util.*;
import java.util.List;
import javax.swing.*;
import javax.swing.table.*;
import static de.iluzio.cashonaut.CsvImport.*;

final class CsvImportPanel extends JPanel {
    enum Action {
        ADD("Importieren"), SKIP("Überspringen"), CHECK("Bitte prüfen");
        final String label;
        Action(String label) { this.label = label; }
        public String toString() { return label; }
    }

    private final List<Row> rows;
    private final Action[] actions;
    private final JLabel count = new JLabel();
    final JTable table;
    final JComboBox<Object> filter = new JComboBox<>();
    private final JTable comparison = new JTable();
    private final JComboBox<String> candidates = new JComboBox<>();

    CsvImportPanel(List<Row> rows) {
        super(new BorderLayout(6, 6));
        this.rows = rows;
        actions = new Action[rows.size()];
        var counts = new EnumMap<State,Integer>(State.class);
        for (int i = 0; i < rows.size(); i++) {
            State state = rows.get(i).state();
            counts.merge(state, 1, Integer::sum);
            actions[i] = switch (state) {
                case NEW -> Action.ADD;
                case REVIEW -> Action.CHECK;
                default -> Action.SKIP;
            };
        }
        var top = new JPanel(new BorderLayout(6, 6));
        filter.addItem("Alle");
        var summary = new StringJoiner("   ·   ");
        for (State state : State.values()) {
            filter.addItem(state);
            summary.add(counts.getOrDefault(state, 0) + " " + state.label);
        }
        top.add(new JLabel(summary.toString()));
        top.add(filter, BorderLayout.EAST);
        add(top, BorderLayout.NORTH);
        var model = new AbstractTableModel() {
            private final String[] titles = {"Zeile", "Prüfung", "Aktion", "Datum", "Betrag", "Gegenpartei", "Verwendungszweck / Fehler"};
            public int getRowCount() { return rows.size(); }
            public int getColumnCount() { return titles.length; }
            public String getColumnName(int c) { return titles[c]; }
            public boolean isCellEditable(int r, int c) { return c == 2 && rows.get(r).state() != State.INVALID; }
            public Object getValueAt(int r, int c) {
                Row row = rows.get(r);
                Entry entry = row.entry();
                return switch (c) {
                    case 0 -> row.line();
                    case 1 -> row.state();
                    case 2 -> actions[r];
                    case 3 -> entry == null ? "" : entry.booking();
                    case 4 -> entry == null ? "" : PotTable.money(entry.amount(), entry.currency());
                    case 5 -> entry == null ? "" : entry.party();
                    default -> entry == null ? row.error() : entry.purpose();
                };
            }
            public void setValueAt(Object value, int r, int c) {
                actions[r] = (Action) value;
                fireTableCellUpdated(r, c);
                updateCount();
            }
        };
        var reviewEditor = new DefaultCellEditor(new JComboBox<>(Action.values()));
        table = new JTable(model) {
            @Override public TableCellEditor getCellEditor(int row, int column) {
                if (column == 2 && rows.get(convertRowIndexToModel(row)).state() == State.REVIEW)
                    return reviewEditor;
                return super.getCellEditor(row, column);
            }
        };
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.putClientProperty("terminateEditOnFocusLost", true);
        table.getTableHeader().setReorderingAllowed(false);
        var choices = new JComboBox<>(new Action[]{Action.ADD, Action.SKIP});
        table.getColumnModel().getColumn(2).setCellEditor(new DefaultCellEditor(choices));
        int[] widths = {50, 150, 135, 95, 110, 150, 280};
        for (int c = 0; c < widths.length; c++) table.getColumnModel().getColumn(c).setPreferredWidth(widths[c]);
        var renderer = new DefaultTableCellRenderer();
        renderer.putClientProperty("html.disable", true);
        table.setDefaultRenderer(Object.class, renderer);
        var sorter = new TableRowSorter<TableModel>(model);
        table.setRowSorter(sorter);
        filter.addActionListener(e -> {
            State state = filter.getSelectedItem() instanceof State s ? s : null;
            sorter.setRowFilter(state == null ? null : new RowFilter<>() {
                public boolean include(Entry<? extends TableModel, ? extends Integer> row) {
                    return rows.get(row.getIdentifier()).state() == state;
                }
            });
            if (table.getRowCount() > 0) table.setRowSelectionInterval(0, 0);
        });
        table.setPreferredScrollableViewportSize(new Dimension(970, 285));
        comparison.setPreferredScrollableViewportSize(new Dimension(970, 165));
        comparison.getTableHeader().setReorderingAllowed(false);
        comparison.setDefaultRenderer(Object.class, new DefaultTableCellRenderer() {
            @Override public Component getTableCellRendererComponent(JTable t, Object value, boolean selected,
                                                                     boolean focus, int r, int c) {
                putClientProperty("html.disable", true);
                super.getTableCellRendererComponent(t, value, selected, focus, r, c);
                boolean different = t.getColumnCount() == 3 && !Objects.equals(t.getValueAt(r, 1), t.getValueAt(r, 2));
                setFont(t.getFont().deriveFont(different ? Font.BOLD : Font.PLAIN));
                setToolTipText(Objects.toString(value, "").replace("<", "‹"));
                return this;
            }
        });
        candidates.addActionListener(e -> compare());
        table.getSelectionModel().addListSelectionListener(e -> {
            int selected = table.getSelectedRow();
            int size = selected < 0 ? 0 : rows.get(table.convertRowIndexToModel(selected)).candidates().size();
            var choicesModel = new DefaultComboBoxModel<String>();
            for (int i = 1; i <= size; i++) choicesModel.addElement("Archivtreffer " + i + " von " + size);
            candidates.setModel(choicesModel);
            candidates.setVisible(size > 1);
            compare();
        });
        var details = new JPanel(new BorderLayout());
        details.add(candidates, BorderLayout.NORTH);
        details.add(new JScrollPane(comparison));
        var split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, new JScrollPane(table), details);
        split.setResizeWeight(.65);
        add(split);
        add(count, BorderLayout.SOUTH);
        updateCount();
        if (!rows.isEmpty()) table.setRowSelectionInterval(0, 0);
    }

    private void updateCount() {
        var list = Arrays.asList(actions);
        count.setText(Collections.frequency(list, Action.ADD) + " zum Import ausgewählt   ·   "
                + Collections.frequency(list, Action.CHECK) + " noch zu prüfen");
    }

    private static Map<String,String> values(Entry e) {
        var map = new LinkedHashMap<String,String>();
        if (e == null) return map;
        map.put("Buchungsdatum", e.booking().toString());
        map.put("Wertstellung", Objects.toString(e.valueDate(), ""));
        map.put("Betrag", PotTable.money(e.amount(), e.currency()));
        map.put("Gegenpartei", e.party());
        map.put("IBAN", e.iban());
        map.put("Verwendungszweck", e.purpose());
        map.put("Buchungstext", e.text());
        map.put("Referenz", e.reference());
        e.details().forEach(map::putIfAbsent);
        return map;
    }

    private void compare() {
        int selected = table.getSelectedRow();
        if (selected < 0) {
            comparison.setModel(new DefaultTableModel());
            return;
        }
        Row row = rows.get(table.convertRowIndexToModel(selected));
        var csv = values(row.entry());
        if (row.entry() == null) csv.put("Fehler", row.error());
        int index = candidates.getSelectedIndex();
        var archive = values(index < 0 ? null : row.candidates().get(index));
        var keys = new LinkedHashSet<>(csv.keySet());
        keys.addAll(archive.keySet());
        var titles = archive.isEmpty() ? new String[]{"Feld", "CSV"} : new String[]{"Feld", "CSV", "Archiv"};
        var model = new DefaultTableModel(titles, 0) {
            public boolean isCellEditable(int r, int c) { return false; }
        };
        for (String key : keys) model.addRow(new Object[]{key, csv.get(key), archive.get(key)});
        comparison.setModel(model);
        comparison.getColumnModel().getColumn(0).setMaxWidth(200);
    }

    List<Entry> selected() {
        if (table.isEditing()) table.getCellEditor().stopCellEditing();
        var result = new ArrayList<Entry>();
        for (int i = 0; i < actions.length; i++) {
            Ledger.check(actions[i] != Action.CHECK, "Bitte für jede mögliche Dublette eine Aktion wählen.");
            if (actions[i] == Action.ADD) result.add(rows.get(i).entry());
        }
        return result;
    }

    static boolean sameBooking(Component parent, Account account, Entry csv, Entry bank) {
        var columns = new JPanel(new GridLayout(1, 2, 8, 0));
        for (var entry : List.of(csv, bank)) {
            var text = new JTextArea(14, 32);
            text.setLineWrap(true);
            text.setWrapStyleWord(true);
            text.setEditable(false);
            values(entry).forEach((key, value) -> text.append(key + "   " + value + "\n"));
            text.setCaretPosition(0);
            var scroll = new JScrollPane(text);
            scroll.setBorder(BorderFactory.createTitledBorder(entry == csv ? "CSV im Archiv" : "HBCI-Abruf"));
            columns.add(scroll);
        }
        String[] options = {"Zusammenführen", "Getrennt behalten", "Abruf abbrechen"};
        var pane = new JOptionPane(new Object[]{"Handelt es sich um dieselbe Buchung?", columns},
                JOptionPane.QUESTION_MESSAGE, JOptionPane.DEFAULT_OPTION, null, options, options[1]);
        Dialogs.show("csv-bank-match", parent, "Buchungen abgleichen – " + account, pane, true);
        if (options[0].equals(pane.getValue())) return true;
        if (options[1].equals(pane.getValue())) return false;
        throw new java.util.concurrent.CancellationException();
    }

    static List<Entry> confirm(Component parent, Ledger ledger, CsvProfile profile, List<Row> rows) {
        var panel = new CsvImportPanel(rows);
        String title = "CSV importieren – " + ledger.account() + " · " + profile.name();
        while (Dialogs.confirm("csv-import", parent, panel, title, JOptionPane.PLAIN_MESSAGE) == JOptionPane.OK_OPTION) {
            try { return panel.selected(); }
            catch (IllegalArgumentException ex) {
                panel.filter.setSelectedItem(State.REVIEW);
                Dialogs.message("csv-review", parent, ex.getMessage(), title, JOptionPane.WARNING_MESSAGE);
            }
        }
        return List.of();
    }
}
