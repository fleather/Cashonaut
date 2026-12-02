package de.homebanking;

import java.awt.*;
import java.awt.event.*;
import java.time.*;
import java.time.format.*;
import java.util.*;
import java.util.List;
import java.util.function.Consumer;
import javax.swing.*;
import javax.swing.table.*;
import net.miginfocom.swing.MigLayout;

final class LedgerPanel extends JPanel {
    private static final Icon TRANSFER_ICON = new Icon() {
        public int getIconWidth() { return 16; }
        public int getIconHeight() { return 14; }
        public void paintIcon(Component c, Graphics g, int x, int y) {
            g.setColor(c.getForeground());
            g.drawLine(x+1, y+4, x+14, y+4);
            g.drawLine(x+11, y+1, x+14, y+4);
            g.drawLine(x+11, y+7, x+14, y+4);
            g.drawLine(x+1, y+9, x+14, y+9);
            g.drawLine(x+1, y+9, x+4, y+6);
            g.drawLine(x+1, y+9, x+4, y+12);
        }
    };
    final Ledger ledger;
    final JButton fetch = new JButton("Konto abrufen");
    final JButton transfer = new JButton("Umschichtung …");
    final JTable history;
    private final List<Movement> rows;
    private final PotNames names;
    private final Consumer<Ledger> save;

    LedgerPanel(Ledger ledger, Runnable refresh) { this(ledger, refresh, null); }

    LedgerPanel(Ledger ledger, Runnable refresh, Consumer<Ledger> save) {
        super(new BorderLayout());
        this.ledger = ledger;
        this.save = save;
        names = new PotNames(ledger);
        rows = ledger.history();
        boolean active = names.active().size() > 1;
        var top = new JPanel(new MigLayout("fillx", "[grow,fill][][]"));
        String saldo = "";
        if (ledger.balance() != null) {
            var balance = ledger.balance();
            var stamp = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm z").withZone(ZoneId.systemDefault());
            saldo = "   ·   Buchungssaldo " + PotTable.money(balance.amount(), balance.currency())
                    + "   ·   Stand " + stamp.format(balance.asOf());
        }
        top.add(new JLabel(ledger.account() + saldo));
        if (active) top.add(transfer);
        transfer.addActionListener(e -> editTransfer(null));
        fetch.addActionListener(e -> refresh.run());
        top.add(fetch);
        add(top, BorderLayout.NORTH);

        var model = new EntriesTable(active || !ledger.transfers().isEmpty() || !ledger.assignments().isEmpty());
        history = new JTable(model) {
            @Override public Component prepareRenderer(TableCellRenderer renderer, int row, int col) {
                Component c = super.prepareRenderer(renderer, row, col);
                if (c instanceof JLabel label) {
                    boolean internal = rows.get(row) instanceof Transfer && "Vorgang".equals(getColumnName(col));
                    label.setIcon(internal ? TRANSFER_ICON : null);
                }
                if (!isRowSelected(row)) c.setForeground(rows.get(row) instanceof Entry entry
                        && entry.status() == Status.PENDING ? Color.GRAY : getForeground());
                return c;
            }
        };
        var cell = new DefaultTableCellRenderer();
        cell.putClientProperty("html.disable", true);
        history.setDefaultRenderer(Object.class, cell);
        history.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        history.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
        for (int i = 0; i < history.getColumnCount(); i++)
            history.getColumnModel().getColumn(i).setPreferredWidth(switch (model.getColumnName(i)) {
                case "Verwendungszweck" -> 320;
                case "Topf" -> 230;
                default -> 140;
            });
        history.addMouseListener(new MouseAdapter() {
            @Override public void mousePressed(MouseEvent e) { showMenu(e); }
            @Override public void mouseReleased(MouseEvent e) { showMenu(e); }
            private void showMenu(MouseEvent e) {
                int row = history.rowAtPoint(e.getPoint());
                if (row < 0 || !e.isPopupTrigger() || !history.isEnabled()) return;
                history.setRowSelectionInterval(row, row);
                JPopupMenu menu = menuFor(row);
                if (menu.getComponentCount() > 0) menu.show(history, e.getX(), e.getY());
            }
        });
        var scroll = new JScrollPane(history);
        if (active) {
            var sidebar = new JScrollPane(new PotTable(ledger, true));
            sidebar.setMinimumSize(new Dimension(150, 0));
            var split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, scroll, sidebar);
            split.setResizeWeight(1.0);
            split.setContinuousLayout(true);
            add(split, BorderLayout.CENTER);
        } else add(scroll, BorderLayout.CENTER);
        setBusy(false);
    }

    void setBusy(boolean busy) {
        fetch.setEnabled(!busy);
        history.setEnabled(!busy);
        transfer.setEnabled(save != null && !busy && !ledger.currency().isBlank());
        transfer.setToolTipText(ledger.currency().isBlank() ? "Die Kontowährung fehlt." : null);
    }

    JPopupMenu menuFor(int row) {
        var menu = new JPopupMenu();
        if (save == null || !history.isEnabled()) return menu;
        Movement movement = rows.get(row);
        if (movement instanceof Entry entry) {
            UUID current = ledger.assignments().getOrDefault(entry.id(), Pot.FREE);
            if (entry.status() != Status.BOOKED || !ledger.active(current) || names.active().size() < 2)
                return menu;
            var options = new JMenu("Geldtopf zuordnen");
            options.setEnabled(!ledger.currency().isBlank() && ledger.currency().equals(entry.currency()));
            if (!options.isEnabled()) options.setToolTipText("Zuordnung nur in Kontowährung möglich.");
            menu.add(options);
            for (PotChoice choice : names.active()) {
                var item = new JRadioButtonMenuItem();
                item.putClientProperty("html.disable", true);
                item.setText(choice.label());
                item.setSelected(current.equals(choice.id()));
                item.addActionListener(e -> commit(ledger.assign(entry.id(), choice.id())));
                options.add(item);
            }
        } else {
            var shift = (Transfer) movement;
            if (ledger.active(shift.source()) && ledger.active(shift.target())) {
                menu.add("Umschichtung bearbeiten …").addActionListener(e -> editTransfer(shift));
                menu.add("Umschichtung löschen …").addActionListener(e -> {
                    if (JOptionPane.showConfirmDialog(this, "Diese Umschichtung löschen?",
                            "Umschichtung löschen", JOptionPane.OK_CANCEL_OPTION) == JOptionPane.OK_OPTION)
                        commit(ledger.deleteTransfer(shift.id()));
                });
            }
        }
        return menu;
    }

    private void commit(Ledger edited) {
        if (history.isEnabled() && save != null) save.accept(edited);
    }

    private void editTransfer(Transfer old) {
        var form = new TransferForm(ledger, names, old);
        while (JOptionPane.showConfirmDialog(this, form, old == null ? "Umschichtung anlegen" : "Umschichtung bearbeiten",
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE) == JOptionPane.OK_OPTION) {
            try {
                var shift = form.value();
                commit(old == null ? ledger.addTransfer(shift) : ledger.editTransfer(shift));
                return;
            } catch (DateTimeParseException ex) {
                JOptionPane.showMessageDialog(this, "Bitte ein gültiges Datum im Format JJJJ-MM-TT eingeben.");
            } catch (IllegalArgumentException ex) {
                JOptionPane.showMessageDialog(this, ex.getMessage());
            }
        }
    }

    private final class EntriesTable extends AbstractTableModel {
        private final List<String> columns;
        private final int extraStart;

        EntriesTable(boolean withPots) {
            columns = new ArrayList<>(withPots ?
                    List.of("Buchungsdatum", "Topf", "Vorgang", "Betrag", "Topfbetrag", "Währung", "Wertstellung") :
                    List.of("Buchungsdatum", "Wertstellung", "Betrag", "Währung"));
            columns.addAll(List.of("Gegenpartei", "Gegen-IBAN", "Verwendungszweck", "Buchungstext"));
            if (!withPots) columns.add("Status");
            extraStart = columns.size();
            ledger.entries().stream().flatMap(e -> e.details().keySet().stream()).distinct().sorted().forEach(columns::add);
        }

        public int getRowCount() { return rows.size(); }
        public int getColumnCount() { return columns.size(); }
        public String getColumnName(int c) { return columns.get(c); }
        public Object getValueAt(int r, int c) {
            Movement movement = rows.get(r);
            String key = columns.get(c);
            if (c >= extraStart) return movement instanceof Entry e ? e.details().get(key) : null;
            if (key.equals("Buchungsdatum")) return movement.booking();
            if (key.equals("Verwendungszweck")) return movement.purpose();
            if (movement instanceof Transfer t) return switch (key) {
                case "Topf" -> names.get(t.source()) + " → " + names.get(t.target());
                case "Vorgang" -> "Umschichtung";
                case "Topfbetrag" -> PotTable.money(t.amount(), t.currency());
                default -> null;
            };
            Entry e = (Entry) movement;
            return switch (key) {
                case "Topf" -> e.status() == Status.PENDING ? null :
                        names.get(ledger.assignments().getOrDefault(e.id(), Pot.FREE)).label();
                case "Status" -> e.status();
                case "Vorgang" -> e.status() == Status.PENDING ? "Vorgemerkt" : "Bankbuchung";
                case "Wertstellung" -> e.valueDate();
                case "Betrag" -> e.amount().toPlainString();
                case "Währung" -> e.currency();
                case "Gegenpartei" -> e.party();
                case "Gegen-IBAN" -> e.iban();
                case "Buchungstext" -> e.text();
                default -> null;
            };
        }
    }
}
