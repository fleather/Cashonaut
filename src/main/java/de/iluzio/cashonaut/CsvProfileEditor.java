package de.iluzio.cashonaut;

import java.awt.*;
import java.io.IOException;
import java.nio.file.Files;
import java.util.*;
import java.util.List;
import javax.swing.*;
import javax.swing.filechooser.FileNameExtensionFilter;
import javax.swing.table.*;
import net.miginfocom.swing.MigLayout;
import static de.iluzio.cashonaut.CsvProfile.*;

final class CsvProfileEditor extends JPanel {
    final JTextField name = new JTextField(18);
    private final JComboBox<String> charset = new JComboBox<>(new String[]{"UTF-8", "windows-1252", "ISO-8859-1", "UTF-16"});
    private final JComboBox<String> separator = new JComboBox<>(new String[]{";", ",", "Tabulator", "|"});
    private final JComboBox<String> quote = new JComboBox<>(new String[]{"\"", "'", "Ohne"});
    private final JComboBox<String> date = new JComboBox<>(CsvSample.DATES);
    private final JComboBox<String> decimal = new JComboBox<>(new String[]{",", "."});
    private final JComboBox<Order> order = new JComboBox<>(Order.values());
    private final JSpinner header = new JSpinner(new SpinnerNumberModel(1, 1, Integer.MAX_VALUE, 1));
    private final JSpinner first = new JSpinner(new SpinnerNumberModel(2, 1, Integer.MAX_VALUE, 1));
    private final JLabel status = new JLabel();
    private final DefaultTableModel mapping = new DefaultTableModel(new String[]{"CSV-Spalte", "Zuordnung", "Beispiel"}, 0) {
        public boolean isCellEditable(int r, int c) { return c == 1; }
    };
    private final JTable columns = new JTable(mapping);
    private final JTable preview = new JTable();
    private List<String> titles = List.of();
    private List<List<String>> rows = List.of();
    private byte[] sample;
    private boolean updating;

    CsvProfileEditor(CsvProfile profile) {
        super(new MigLayout("fill, wrap 4", "[][grow,fill][][grow,fill]", "[][][][][][grow,fill][][grow,fill]"));
        var browse = new JButton("Beispiel-CSV auswählen …");
        add(new JLabel("Profilname")); add(name); add(browse, "span 2");
        add(new JLabel("Zeichensatz")); add(charset); add(new JLabel("Spaltentrenner")); add(separator);
        add(new JLabel("Kopfzeile")); add(header); add(new JLabel("Erste Datenzeile")); add(first);
        add(new JLabel("Datumsformat")); add(date); add(new JLabel("Dezimaltrenner")); add(decimal);
        add(new JLabel("Textbegrenzung")); add(quote); add(new JLabel("Reihenfolge")); add(order);
        columns.getTableHeader().setReorderingAllowed(false);
        for (var table : List.of(columns, preview)) {
            var renderer = new DefaultTableCellRenderer();
            renderer.putClientProperty("html.disable", true);
            table.setDefaultRenderer(Object.class, renderer);
        }
        columns.getColumnModel().getColumn(1).setCellEditor(new DefaultCellEditor(new JComboBox<>(Field.values())));
        columns.putClientProperty("terminateEditOnFocusLost", true);
        columns.setPreferredScrollableViewportSize(new Dimension(710, 185));
        add(new JScrollPane(columns), "span 4, grow");
        add(status, "span 4");
        preview.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
        preview.setPreferredScrollableViewportSize(new Dimension(710, 115));
        add(new JScrollPane(preview), "span 4, grow");
        browse.addActionListener(e -> choose(this, false));
        for (var combo : List.of(charset, separator, quote)) combo.addActionListener(e -> refresh());
        for (var spinner : List.of(header, first)) spinner.addChangeListener(e -> refresh());
        for (var combo : List.of(date, decimal)) combo.addActionListener(e -> showPreview());
        mapping.addTableModelListener(e -> showPreview());
        if (profile != null) populate(profile);
    }

    boolean choose(Component parent, boolean detect) {
        var chooser = new JFileChooser();
        chooser.setFileFilter(new FileNameExtensionFilter("CSV-Dateien", "csv", "tsv", "txt"));
        if (chooser.showOpenDialog(parent) != JFileChooser.APPROVE_OPTION) return false;
        try {
            byte[] data = Files.readAllBytes(chooser.getSelectedFile().toPath());
            if (detect) load(data);
            else {
                sample = data;
                refresh();
            }
            return true;
        } catch (IOException | IllegalArgumentException ex) {
            Dialogs.message("csv-error", parent, ex.getMessage(), "CSV konnte nicht gelesen werden", JOptionPane.ERROR_MESSAGE);
            return false;
        }
    }

    void load(byte[] data) throws IOException {
        var profile = CsvSample.detect(data);
        sample = data;
        populate(profile);
    }

    private void populate(CsvProfile profile) {
        updating = true;
        name.setText(profile.name());
        charset.setSelectedItem(profile.charset());
        separator.setSelectedItem(profile.separator() == '\t' ? "Tabulator" : String.valueOf(profile.separator()));
        quote.setSelectedItem(profile.quote().isEmpty() ? "Ohne" : profile.quote());
        header.setValue(profile.header());
        first.setValue(profile.first());
        date.setSelectedItem(profile.dateFormat());
        decimal.setSelectedItem(String.valueOf(profile.decimal()));
        order.setSelectedItem(profile.order());
        setColumns(profile.headers(), profile.fields());
        updating = false;
        refresh();
    }

    private void setColumns(List<String> headers, List<Field> fields) {
        titles = headers;
        mapping.setRowCount(0);
        for (int i = 0; i < titles.size(); i++) mapping.addRow(new Object[]{titles.get(i), fields.get(i), ""});
    }

    private CsvProfile current() {
        var fields = new ArrayList<Field>();
        for (int i = 0; i < mapping.getRowCount(); i++) fields.add((Field) mapping.getValueAt(i, 1));
        String delimiter = (String) separator.getSelectedItem();
        return new CsvProfile(name.getText().strip(), (String) charset.getSelectedItem(),
                "Tabulator".equals(delimiter) ? '\t' : delimiter.charAt(0),
                quote.getSelectedIndex() == 2 ? "" : (String) quote.getSelectedItem(),
                (int) header.getValue(), (int) first.getValue(), (String) date.getSelectedItem(),
                decimal.getSelectedIndex() == 0 ? ',' : '.', (Order) order.getSelectedItem(), titles, fields);
    }

    CsvProfile result() {
        if (columns.isEditing()) columns.getCellEditor().stopCellEditing();
        var profile = current();
        profile.validate();
        Ledger.check(sample == null || rows.size() >= profile.first(), "Bitte die Beispiel-CSV und Zeilenangaben prüfen.");
        return profile;
    }

    private void refresh() {
        if (updating) return;
        if (sample == null) {
            status.setText("Für die Vorschau eine Beispiel-CSV auswählen.");
            return;
        }
        updating = true;
        try {
            var profile = current();
            rows = CsvSample.read(sample, profile.charset(), profile.separator(), profile.quote());
            Ledger.check(rows.size() >= Math.max(profile.header(), profile.first()), "Zeile außerhalb der CSV-Datei");
            var headers = rows.get(profile.header() - 1);
            if (!headers.equals(titles)) {
                var fields = CsvSample.guess(headers);
                for (int i = 0; i < headers.size(); i++) {
                    int old = titles.indexOf(headers.get(i));
                    if (old >= 0) fields.set(i, profile.fields().get(old));
                }
                setColumns(headers, fields);
            }
            var example = rows.get(profile.first() - 1);
            for (int i = 0; i < titles.size(); i++) mapping.setValueAt(i < example.size() ? example.get(i) : "", i, 2);
        } catch (IOException | IllegalArgumentException ex) {
            rows = List.of();
            preview.setModel(new DefaultTableModel());
            status.setText("CSV-Einstellungen prüfen – " + ex.getMessage());
            return;
        } finally { updating = false; }
        showPreview();
    }

    private void showPreview() {
        if (updating || rows.isEmpty()) return;
        var profile = current();
        if (!profile.fields().containsAll(List.of(Field.DATE, Field.AMOUNT))) {
            status.setText("Für die Vorschau bitte Buchungsdatum und Betrag zuordnen.");
            preview.setModel(new DefaultTableModel());
            return;
        }
        var values = new ArrayList<Map<String,String>>();
        var keys = new LinkedHashSet<String>();
        for (int i = profile.first() - 1; i < Math.min(rows.size(), profile.first() + 19); i++) {
            Map<String,String> parsed;
            try { parsed = profile.interpret(rows.get(i)); }
            catch (IllegalArgumentException | java.time.format.DateTimeParseException ex) {
                parsed = Map.of("Fehler", "Zeile " + (i + 1) + " – " + ex.getMessage());
            }
            keys.addAll(parsed.keySet());
            values.add(parsed);
        }
        var model = new DefaultTableModel(keys.toArray(), 0) {
            public boolean isCellEditable(int r, int c) { return false; }
        };
        for (var row : values) model.addRow(keys.stream().map(row::get).toArray());
        preview.setModel(model);
        for (var column : Collections.list(preview.getColumnModel().getColumns())) column.setPreferredWidth(155);
        status.setText("Vorschau der ersten " + values.size() + " Datensätze in Dateireihenfolge");
    }
}
