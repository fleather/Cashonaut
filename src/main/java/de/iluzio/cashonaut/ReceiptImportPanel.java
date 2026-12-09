package de.iluzio.cashonaut;

import java.awt.*;
import java.awt.event.*;
import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import java.util.List;
import java.util.concurrent.*;
import java.util.function.*;
import java.util.regex.Pattern;
import javax.swing.*;
import javax.swing.event.*;
import javax.swing.table.*;
import net.miginfocom.swing.MigLayout;

final class ReceiptImportPanel extends JPanel {
    private final ReceiptImportTable model;
    private final ReceiptArchive files;
    private final WorkbookStore store;
    private final Consumer<Archive> saved;
    private final JTable receipts;
    private final JLabel preview = new JLabel("", SwingConstants.CENTER);
    private final JLabel status = new JLabel("Belege werden geprüft …");
    private final JComboBox<Object> candidates = new JComboBox<>();
    private final JButton search = new JButton("Erneut zuordnen");
    private final JButton ok = new JButton("OK");
    private final JButton close = new JButton("Abbrechen");
    private SwingWorker<?,?> analysis, previewTask;
    private final Runnable closeDialog;
    private final Supplier<ReceiptRecognizer> recognizer;
    private final JSplitPane split, lower;
    private boolean updatingCandidates, committing, dismissed;

    static void showDialog(JFrame owner, List<Path> paths, Archive archive, WorkbookStore store,
                           BookingColumnLayout columns, Consumer<Archive> saved) {
        var dialog = new JDialog(owner, "Belege importieren", true);
        var panel = new ReceiptImportPanel(paths, archive, store, saved, dialog::dispose, OpenAIReceipts::configured, columns);
        dialog.setContentPane(panel);
        dialog.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        dialog.addWindowListener(new WindowAdapter() {
            @Override public void windowClosing(WindowEvent e) { panel.dismiss(); }
            @Override public void windowOpened(WindowEvent e) { panel.start(); }
        });
        var screen = owner.getGraphicsConfiguration().getBounds();
        dialog.setSize(Math.min(1400, screen.width - 40), Math.min(850, screen.height - 70));
        dialog.setLocationRelativeTo(owner);
        WindowPreferences.track(dialog, "receipt-import");
        dialog.setVisible(true);
    }

    ReceiptImportPanel(List<Path> paths, Archive archive, WorkbookStore store, Consumer<Archive> saved,
                       Runnable closeDialog, Supplier<ReceiptRecognizer> recognizer, BookingColumnLayout columns) {
        super(new BorderLayout());
        this.closeDialog = closeDialog;
        this.recognizer = recognizer;
        model = new ReceiptImportTable(archive, paths);
        this.store = store;
        files = new ReceiptArchive(store.receiptDirectory());
        this.saved = saved;
        receipts = new JTable(model) {
            @Override public String getToolTipText(MouseEvent e) {
                int row = rowAtPoint(e.getPoint()), col = columnAtPoint(e.getPoint());
                if (row < 0 || col < 0) return null;
                return getColumnName(col) + " · " + Objects.toString(getValueAt(row, col), "");
            }
        };
        configureTable(receipts, new DefaultTableCellRenderer());
        var total = receipts.getColumn("Gesamtbetrag");
        total.setCellRenderer(new BoldAmountRenderer());
        var amountField = new JTextField();
        amountField.setFont(receipts.getFont().deriveFont(Font.BOLD));
        total.setCellEditor(new DefaultCellEditor(amountField));
        receipts.putClientProperty("terminateEditOnFocusLost", true);
        receipts.setDefaultEditor(ImportChoice.class, new DefaultCellEditor(new JComboBox<>(ImportChoice.values())));
        int[] widths = {125, 100, 145, 88, 70, 180, 125, 150, 140, 180};
        for (int i = 0; i < widths.length; i++) receipts.getColumnModel().getColumn(i).setPreferredWidth(widths[i]);
        TableWidths.RECEIPTS.track(receipts);
        var top = new JPanel(new BorderLayout(0, 4));
        top.add(new JScrollPane(receipts));
        var matchBar = new JPanel(new MigLayout("fillx", "[][grow,fill][]"));
        matchBar.add(new JLabel("Buchung zum Beleg"));
        candidates.setPrototypeDisplayValue("Konto · Buchung · Händler");
        plainChoices(candidates);
        matchBar.add(candidates);
        matchBar.add(search);
        top.add(matchBar, BorderLayout.SOUTH);

        lower = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, new JScrollPane(preview), history(archive, columns));
        lower.setResizeWeight(.40);
        split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, top, lower);
        split.setResizeWeight(.43);
        var footer = new JPanel(new MigLayout("fillx", "[grow,fill][][]", "[][]"));
        footer.add(new JLabel("Nach erfolgreichem Import werden die Quelldateien gelöscht."), "span, wrap");
        footer.add(status);
        footer.add(close);
        footer.add(ok);
        add(split);
        add(footer, BorderLayout.SOUTH);

        receipts.getSelectionModel().addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) { showCandidates(); showPreview(); }
        });
        model.addTableModelListener(e -> showCandidates());
        candidates.addActionListener(e -> {
            if (updatingCandidates || model.locked || receipts.getSelectedRow() < 0) return;
            if (candidates.getSelectedItem() instanceof ReceiptMatch match) model.select(receipts.getSelectedRow(), match);
            else model.clearSelection(receipts.getSelectedRow());
        });
        search.addActionListener(e -> { finishEditing(); model.searchAgain(); });
        ok.addActionListener(e -> commit());
        close.addActionListener(e -> dismiss());
        ok.setEnabled(false);
    }

    void start() {
        split.setDividerLocation(.43);
        lower.setDividerLocation(.40);
        receipts.setRowSelectionInterval(0, 0);
        analyse();
    }

    private static void configureTable(JTable table, DefaultTableCellRenderer renderer) {
        table.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        renderer.putClientProperty("html.disable", true);
        table.setDefaultRenderer(Object.class, renderer);
    }

    private static void plainChoices(JComboBox<?> combo) {
        var renderer = new DefaultListCellRenderer();
        renderer.putClientProperty("html.disable", true);
        combo.setRenderer(renderer);
    }

    private JPanel history(Archive archive, BookingColumnLayout columns) {
        var panel = new JPanel(new BorderLayout());
        var ledgers = archive.ledgers().stream().filter(Ledger::managed).toList();
        var accounts = new JComboBox<>(ledgers.stream().map(Ledger::account).toArray(Account[]::new));
        plainChoices(accounts);
        var query = new JTextField(16);
        var controls = new JPanel(new MigLayout("fillx", "[][grow,fill]"));
        controls.add(new JLabel("Konto")); controls.add(accounts, "wrap");
        controls.add(new JLabel("Umsätze suchen")); controls.add(query);
        var table = new JTable();
        configureTable(table, new BookingCellRenderer());
        var sorter = new TableRowSorter<TableModel>();
        Runnable select = () -> {
            int index = accounts.getSelectedIndex();
            if (index < 0) return;
            Ledger ledger = ledgers.get(index);
            var entries = new EntriesTable(ledger, new PotNames(ledger));
            table.setModel(entries);
            BookingAmountRenderer.install(table, entries);
            sorter.setModel(entries);
            table.setRowSorter(sorter);
            for (int c = 0; c < entries.getColumnCount(); c++)
                table.getColumnModel().getColumn(c).setPreferredWidth("Verwendungszweck".equals(entries.getColumnName(c)) ? 250 : 115);
            columns.apply(table);
            TableWidths.BOOKINGS.track(table);
        };
        accounts.addActionListener(e -> select.run());
        select.run();
        query.getDocument().addDocumentListener(new DocumentListener() {
            private void filter() { sorter.setRowFilter(RowFilter.regexFilter("(?iu)" + Pattern.quote(query.getText()))); }
            public void changedUpdate(DocumentEvent e) { filter(); }
            public void insertUpdate(DocumentEvent e) { filter(); }
            public void removeUpdate(DocumentEvent e) { filter(); }
        });
        panel.add(controls, BorderLayout.NORTH);
        panel.add(new JScrollPane(table));
        return panel;
    }

    private void showCandidates() {
        updatingCandidates = true;
        try {
            candidates.removeAllItems();
            int index = receipts.getSelectedRow();
            if (index < 0) { candidates.setEnabled(false); return; }
            var row = model.rows.get(index);
            candidates.addItem(row.matches.isEmpty() ? row.matching : "Buchung auswählen …");
            row.matches.forEach(candidates::addItem);
            if (row.selected != null) candidates.setSelectedItem(row.selected);
            candidates.setEnabled(!model.locked && !row.matches.isEmpty());
        } finally { updatingCandidates = false; }
    }

    private void showPreview() {
        if (previewTask != null) previewTask.cancel(true);
        preview.setIcon(null);
        int index = receipts.getSelectedRow();
        if (index < 0) return;
        var row = model.rows.get(index);
        Path path = row.archivedCopy == null ? row.path : row.archivedCopy;
        ReceiptBounds bounds = row.archivedCopy == null ? row.bounds : null;
        preview.setText("Vorschau wird geladen …");
        int width = Math.max(300, preview.getParent().getWidth() - 12);
        previewTask = new SwingWorker<ImageIcon,Void>() {
            protected ImageIcon doInBackground() throws IOException {
                return new ImageIcon(ReceiptFile.preview(path, width, 2400, bounds));
            }
            protected void done() {
                if (isCancelled() || dismissed) return;
                try { preview.setIcon(get()); preview.setText(""); }
                catch (Exception ex) { preview.setText("Vorschau nicht verfügbar · " + cause(ex)); }
            }
        };
        previewTask.execute();
    }

    private void analyse() {
        var paths = model.rows.stream().map(row -> row.path).toList();
        analysis = new SwingWorker<Void,ReceiptAnalysis.Update>() {
            protected Void doInBackground() throws Exception {
                ReceiptAnalysis.run(paths, files, recognizer.get(), this::isCancelled, this::publish);
                return null;
            }
            protected void process(List<ReceiptAnalysis.Update> updates) {
                if (isCancelled() || dismissed) return;
                for (var u : updates) {
                    if (u.finished()) {
                        model.ready(u.index(), u.file(), u.data(), u.status());
                        if (u.index() == receipts.getSelectedRow() && u.data().bounds() != null) showPreview();
                    }
                    else {
                        model.rows.get(u.index()).recognition = u.status();
                        model.fireTableCellUpdated(u.index(), 6);
                    }
                }
            }
            protected void done() {
                if (isCancelled() || dismissed) return;
                try {
                    get();
                    status.setText("Belegdaten und Importentscheidungen prüfen.");
                    ok.setEnabled(true);
                } catch (Exception ex) { status.setText("Prüfung fehlgeschlagen · " + cause(ex)); }
            }
        };
        analysis.execute();
    }

    private void finishEditing() {
        if (receipts.isEditing()) receipts.getCellEditor().stopCellEditing();
    }

    private void commit() {
        finishEditing();
        List<ReceiptArchive.Item> items;
        try { items = model.decisions(); }
        catch (IllegalArgumentException ex) {
            Dialogs.message("receipt-validation", this, ex.getMessage(), "Importentscheidung prüfen", JOptionPane.WARNING_MESSAGE);
            return;
        }
        if (items.isEmpty()) { dismiss(); return; }
        committing = true;
        model.locked = true;
        search.setEnabled(false);
        showCandidates();
        ok.setEnabled(false);
        close.setEnabled(false);
        status.setText("Belege werden archiviert …");
        new SwingWorker<ReceiptArchive.Result,Void>() {
            protected ReceiptArchive.Result doInBackground() throws IOException {
                return files.importAll(model.archive, items, store::save);
            }
            protected void done() {
                try {
                    var result = get();
                    saved.accept(result.archive());
                    for (var row : model.rows) {
                        var outcome = result.outcomes().get(row.path);
                        row.result = outcome == null ? "Übersprungen" : outcome.message();
                        row.archivedCopy = outcome == null ? null : outcome.copy();
                    }
                    long count = result.outcomes().values().stream().filter(ReceiptArchive.Outcome::archived).count();
                    boolean warnings = result.outcomes().values().stream().anyMatch(ReceiptArchive.Outcome::needsAttention);
                    status.setText(count + " von " + items.size() + " Belegen archiviert."
                            + (warnings ? " Bitte Hinweise in der Spalte Importstatus prüfen." : ""));
                    receipts.scrollRectToVisible(receipts.getCellRect(Math.max(0, receipts.getSelectedRow()),
                            receipts.convertColumnIndexToView(model.getColumnCount() - 1), true));
                } catch (Exception ex) {
                    status.setText("Übernahme fehlgeschlagen · " + cause(ex));
                    Dialogs.message("receipt-import-error", ReceiptImportPanel.this, cause(ex), "Belegimport", JOptionPane.ERROR_MESSAGE);
                } finally {
                    committing = false;
                    close.setText("Schließen");
                    close.setEnabled(true);
                    ok.setVisible(false);
                    model.fireTableRowsUpdated(0, model.rows.size() - 1);
                }
            }
        }.execute();
    }

    private static String cause(Exception e) {
        return Refresh.message(e instanceof ExecutionException && e.getCause() != null ? e.getCause() : e);
    }

    private void dismiss() {
        if (committing || dismissed) return;
        dismissed = true;
        if (analysis != null) analysis.cancel(true);
        if (previewTask != null) previewTask.cancel(true);
        closeDialog.run();
    }
}
