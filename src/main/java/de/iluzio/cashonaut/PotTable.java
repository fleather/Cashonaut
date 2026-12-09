package de.iluzio.cashonaut;

import java.awt.*;
import java.math.BigDecimal;
import java.text.NumberFormat;
import java.util.*;
import java.util.List;
import javax.swing.*;
import javax.swing.table.*;

record PotChoice(UUID id, String label) {
    @Override public String toString() { return label; }
}

final class PotNames {
    private final Map<UUID, PotChoice> names = new LinkedHashMap<>();
    private final List<PotChoice> active = new ArrayList<>();

    PotNames(Ledger ledger) {
        var free = new PotChoice(Pot.FREE, "Ungebunden");
        names.put(free.id(), free);
        active.add(free);
        Map<String, Integer> counts = new HashMap<>(Map.of(free.label(), 1));
        ledger.pots().forEach(p -> counts.merge(p.name(), 1, Integer::sum));
        Set<String> used = new HashSet<>(counts.keySet());
        int index = 0;
        for (Pot pot : ledger.pots()) {
            index++;
            String label = pot.name();
            if (label.isBlank() || counts.get(label) > 1 || pot.archived()) {
                String suffix = pot.archived() ? "archiviert, " : "";
                label += " [" + suffix + "Topf " + index + "]";
                while (!used.add(label)) label += "·";
            }
            var choice = new PotChoice(pot.id(), label);
            names.put(pot.id(), choice);
            if (!pot.archived()) active.add(choice);
        }
    }

    PotChoice get(UUID id) { return names.get(id); }
    List<PotChoice> active() { return List.copyOf(active); }
}

final class PotTable extends JTable {
    private List<PotChoice> rows;
    PotTable(Ledger ledger, boolean includeFree) {
        showLedger(ledger, includeFree);
        setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        setAutoCreateRowSorter(false);
        getTableHeader().setReorderingAllowed(false);
        setPreferredScrollableViewportSize(new Dimension(275, 160));
        setDefaultRenderer(BigDecimal.class, new DefaultTableCellRenderer() {
            @Override public Component getTableCellRendererComponent(JTable table, Object value,
                    boolean selected, boolean focus, int row, int column) {
                BigDecimal amount = (BigDecimal) value;
                var cell = (JLabel) super.getTableCellRendererComponent(table, money(amount, unit),
                        selected, focus, row, column);
                cell.setHorizontalAlignment(SwingConstants.RIGHT);
                if (!selected) cell.setForeground(amount != null && amount.signum() < 0 ?
                        new Color(155, 64, 57) : table.getForeground());
                return cell;
            }
        });
        var nameRenderer = new DefaultTableCellRenderer();
        nameRenderer.putClientProperty("html.disable", true);
        setDefaultRenderer(String.class, nameRenderer);
    }

    private String unit;
    void showLedger(Ledger ledger, boolean includeFree) {
        var choices = new PotNames(ledger).active();
        rows = includeFree ? choices : choices.subList(1, choices.size());
        unit = ledger.currency();
        var balances = ledger.balances();
        setModel(new AbstractTableModel() {
            public int getRowCount() { return rows.size(); }
            public int getColumnCount() { return 2; }
            public String getColumnName(int c) { return c == 0 ? "Geldtopf" : "Saldo"; }
            public Class<?> getColumnClass(int c) { return c == 0 ? String.class : BigDecimal.class; }
            public Object getValueAt(int r, int c) {
                var choice = rows.get(r);
                return c == 0 ? choice.label() : balances.get(choice.id());
            }
        });
        (includeFree ? TableWidths.POT_SIDEBAR : TableWidths.POT_SETTINGS).track(this);
    }

    UUID selectedId() { return getSelectedRow() < 0 ? null : rows.get(getSelectedRow()).id(); }

    static String money(BigDecimal amount, String currency) {
        if (amount == null) return "Nicht verfügbar";
        NumberFormat format = NumberFormat.getNumberInstance(Locale.GERMANY);
        format.setMinimumFractionDigits(2);
        format.setMaximumFractionDigits(Math.max(2, amount.scale()));
        return format.format(amount) + (currency.isBlank() ? "" : " " + currency);
    }
}
