package de.iluzio.cashonaut;

import java.awt.*;
import java.awt.event.*;
import java.time.*;
import java.time.format.*;
import java.util.*;
import java.util.List;
import java.util.function.Consumer;
import javax.swing.*;
import javax.swing.event.*;
import net.miginfocom.swing.MigLayout;

final class LedgerPanel extends JPanel {
    private static final Icon RECEIPT_ICON = new Icon() {
        public int getIconWidth() { return 16; }
        public int getIconHeight() { return 16; }
        public void paintIcon(Component c, Graphics g, int x, int y) {
            Graphics paper = g.create(x, y, 16, 16);
            try {
                paper.setColor(c.getForeground());
                paper.drawPolygon(new int[]{2, 13, 13, 11, 9, 7, 5, 2},
                        new int[]{1, 1, 14, 12, 14, 12, 14, 12}, 8);
                for (int line = 4; line <= 8; line += 2) paper.drawLine(4, line, 11, line);
            } finally { paper.dispose(); }
        }
    };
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
    final JButton importCsv = new JButton("CSV importieren …");
    final JButton transfer = new JButton("Umschichtung …");
    final JTable history;
    final JTextField filter = new JTextField(30);
    private final List<Movement> rows;
    private final PotNames names;
    private final Consumer<Ledger> save;

    LedgerPanel(Ledger ledger, Runnable refresh) { this(ledger, refresh, null); }

    LedgerPanel(Ledger ledger, Runnable refresh, Consumer<Ledger> save) {
        this(ledger, refresh, save, null);
    }

    LedgerPanel(Ledger ledger, Runnable refresh, Consumer<Ledger> save, Consumer<String> openReceipt) {
        super(new BorderLayout());
        this.ledger = ledger;
        this.save = save;
        names = new PotNames(ledger);
        var model = new EntriesTable(ledger, names);
        rows = model.rows;
        boolean active = names.active().size() > 1;
        var top = new JPanel(new MigLayout("fillx", "[grow,fill][][][]"));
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
        top.add(importCsv);
        top.add(fetch);
        add(top, BorderLayout.NORTH);

        history = new JTable(model);
        var sorter = new BookingRowSorter();
        sorter.setModel(model);
        history.setRowSorter(sorter);
        for (int c = 0; c < model.getColumnCount(); c++) sorter.setSortable(c, false);

        var filterBar = new JPanel(new FlowLayout(FlowLayout.CENTER));
        var filterLabel = new JLabel("Filter:");
        filterLabel.setLabelFor(filter);
        filterBar.add(filterLabel);
        filterBar.add(filter);
        top.add(filterBar, "newline, span, growx");
        filter.getDocument().addDocumentListener(new DocumentListener() {
            private void update() {
                sorter.setRowFilter(BookingFilter.of(filter.getText()));
                int selected = history.getSelectedRow();
                if (selected >= 0 && history.getColumnCount() > 0) {
                    Rectangle visible = history.getVisibleRect();
                    Rectangle cell = history.getCellRect(selected, 0, true);
                    history.scrollRectToVisible(new Rectangle(visible.x, cell.y, visible.width, cell.height));
                }
            }
            public void insertUpdate(DocumentEvent e) { update(); }
            public void removeUpdate(DocumentEvent e) { update(); }
            public void changedUpdate(DocumentEvent e) { update(); }
        });
        var cell = new BookingCellRenderer() {
            @Override public Component getTableCellRendererComponent(JTable table, Object value,
                    boolean selected, boolean focus, int row, int col) {
                super.getTableCellRendererComponent(table, value, selected, focus, row, col);
                Movement movement = rows.get(table.convertRowIndexToModel(row));
                int modelColumn = table.convertColumnIndexToModel(col);
                boolean internal = movement instanceof Transfer && model.isField(modelColumn, EntriesTable.Field.TYPE);
                boolean receipt = model.isField(modelColumn, EntriesTable.Field.RECEIPT)
                        && movement instanceof Entry e && !e.receipt().isEmpty();
                setIcon(receipt ? RECEIPT_ICON : internal ? TRANSFER_ICON : null);
                if (receipt) setText("");
                setHorizontalAlignment(receipt ? SwingConstants.CENTER : SwingConstants.LEADING);
                setToolTipText(receipt ? "Beleg öffnen: " + ((Entry) movement).receipt() : null);
                if (!selected && movement instanceof Entry entry && entry.status() == Status.PENDING)
                    setForeground(Color.GRAY);
                return this;
            }
        };
        history.setDefaultRenderer(Object.class, cell);
        BookingAmountRenderer.install(history, model);
        history.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        history.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
        for (int i = 0; i < history.getColumnCount(); i++)
            history.getColumnModel().getColumn(i).setPreferredWidth(switch (model.getColumnName(i)) {
                case "Beleg" -> 54;
                case "Verwendungszweck" -> 320;
                case "Topf" -> 230;
                default -> 140;
            });
        TableWidths.BOOKINGS.track(history);
        history.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent e) {
                if (!history.isEnabled() || openReceipt == null || !SwingUtilities.isLeftMouseButton(e) || e.getClickCount() != 1) return;
                int row = history.rowAtPoint(e.getPoint()), col = history.columnAtPoint(e.getPoint());
                if (row >= 0 && col >= 0 && model.isField(history.convertColumnIndexToModel(col), EntriesTable.Field.RECEIPT)
                        && rows.get(history.convertRowIndexToModel(row)) instanceof Entry entry && !entry.receipt().isEmpty()) openReceipt.accept(entry.receipt());
            }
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
        importCsv.setEnabled(!busy);
        history.setEnabled(!busy);
        transfer.setEnabled(save != null && !busy && !ledger.currency().isBlank());
        transfer.setToolTipText(ledger.currency().isBlank() ? "Die Kontowährung fehlt." : null);
    }

    JPopupMenu menuFor(int row) {
        var menu = new JPopupMenu();
        if (save == null || !history.isEnabled()) return menu;
        Movement movement = rows.get(history.convertRowIndexToModel(row));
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
                    if (Dialogs.confirm("transfer-delete", this, "Diese Umschichtung löschen?",
                            "Umschichtung löschen", JOptionPane.QUESTION_MESSAGE) == JOptionPane.OK_OPTION)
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
        while (Dialogs.confirm(old == null ? "transfer-create" : "transfer-edit", this, form,
                old == null ? "Umschichtung anlegen" : "Umschichtung bearbeiten", JOptionPane.PLAIN_MESSAGE) == JOptionPane.OK_OPTION) {
            try {
                var shift = form.value();
                commit(old == null ? ledger.addTransfer(shift) : ledger.editTransfer(shift));
                return;
            } catch (DateTimeParseException ex) {
                Dialogs.message("transfer-validation", this, "Bitte ein gültiges Datum im Format JJJJ-MM-TT eingeben.",
                        "Umschichtung", JOptionPane.INFORMATION_MESSAGE);
            } catch (IllegalArgumentException ex) {
                Dialogs.message("transfer-validation", this, ex.getMessage(), "Umschichtung", JOptionPane.INFORMATION_MESSAGE);
            }
        }
    }

}
