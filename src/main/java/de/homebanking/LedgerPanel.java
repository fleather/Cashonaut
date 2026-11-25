package de.homebanking;

import java.awt.*;
import java.util.*;
import java.util.List;
import javax.swing.*;
import javax.swing.table.*;
import net.miginfocom.swing.MigLayout;

final class LedgerPanel extends JPanel {
    final Ledger ledger;
    final JButton fetch = new JButton("Konto abrufen");
    LedgerPanel(Ledger ledger, Runnable refresh) {
        super(new BorderLayout());
        this.ledger = ledger;
        var top = new JPanel(new MigLayout("fillx", "[grow,fill][]"));
        var sorted = ledger.entries().stream().sorted(Comparator.comparing(Entry::booking,
                Comparator.nullsLast(Comparator.reverseOrder()))).toList();
        String saldo = sorted.stream().filter(e -> e.details().containsKey("Saldo"))
                .max(Comparator.comparing((Entry e) -> e.details().getOrDefault("Saldostand", ""))
                        .thenComparing(Entry::booking, Comparator.nullsFirst(Comparator.naturalOrder())))
                .map(e -> "   ·   Buchungssaldo " + e.details().get("Saldo") + " "
                        + e.details().getOrDefault("Saldo Währung", "")).orElse("");
        top.add(new JLabel(ledger.account() + saldo));
        fetch.addActionListener(e -> refresh.run());
        top.add(fetch);
        add(top, BorderLayout.NORTH);
        var model = new EntriesTable(sorted);
        JTable table = new JTable(model) {
            @Override public Component prepareRenderer(TableCellRenderer renderer, int row, int col) {
                Component c = super.prepareRenderer(renderer, row, col);
                if (!isRowSelected(row)) c.setForeground(sorted.get(row).status() == Status.PENDING ?
                        Color.GRAY : getForeground());
                return c;
            }
        };
        table.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
        for (int i = 0; i < table.getColumnCount(); i++)
            table.getColumnModel().getColumn(i).setPreferredWidth(i == 6 ? 320 : 145);
        add(new JScrollPane(table), BorderLayout.CENTER);
    }

    private static final class EntriesTable extends AbstractTableModel {
        private static final List<String> BASE = List.of("Buchungsdatum", "Wertstellung", "Betrag",
                "Währung", "Gegenpartei", "Gegen-IBAN", "Verwendungszweck", "Buchungstext", "Status");
        private final List<Entry> entries;
        private final List<String> extra;
        EntriesTable(List<Entry> entries) {
            this.entries = entries;
            extra = entries.stream().flatMap(e -> e.details().keySet().stream()).distinct().sorted().toList();
        }
        public int getRowCount() { return entries.size(); }
        public int getColumnCount() { return BASE.size() + extra.size(); }
        public String getColumnName(int c) { return c < BASE.size() ? BASE.get(c) : extra.get(c - BASE.size()); }
        public Object getValueAt(int r, int c) {
            Entry e = entries.get(r);
            return switch (c) {
                case 0 -> e.booking(); case 1 -> e.valueDate(); case 2 -> e.amount().toPlainString();
                case 3 -> e.currency(); case 4 -> e.party(); case 5 -> e.iban(); case 6 -> e.purpose();
                case 7 -> e.text(); case 8 -> e.status(); default -> e.details().get(getColumnName(c));
            };
        }
    }
}
