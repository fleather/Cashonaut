package de.iluzio.cashonaut;

import java.nio.file.Path;
import java.time.format.DateTimeParseException;
import java.util.*;
import javax.swing.table.AbstractTableModel;

enum ImportChoice {
    SKIP("Nicht importieren"), LINK("Mit Zuordnung"), ALONE("Ohne Zuordnung");
    private final String label;
    ImportChoice(String label) { this.label = label; }
    @Override public String toString() { return label; }
}

final class ReceiptImportTable extends AbstractTableModel {
    static final class Row {
        final Path path;
        ReceiptFile file;
        ReceiptBounds bounds;
        Path archivedCopy;
        final String[] fields = {"", "", "", ""};
        List<ReceiptMatch> matches = List.of();
        ReceiptMatch selected;
        ImportChoice choice = ImportChoice.SKIP;
        boolean explicitChoice;
        String recognition = "Wartet", matching = "Ausstehend", result = "";
        Row(Path path) { this.path = path; }
        ReceiptData data() { return ReceiptData.parse(fields[0], fields[1], fields[2], fields[3], bounds); }
    }

    private static final List<String> HEAD = List.of("Dateiname", "Händler", "Kaufdatum (JJJJ-MM-TT)", "Gesamtbetrag",
            "Währung", "Vorgeschlagene Buchung · Konto", "Erkennung", "Zuordnung", "Entscheidung", "Importstatus");
    final List<Row> rows;
    final Archive archive;
    boolean locked;

    ReceiptImportTable(Archive archive, List<Path> paths) {
        this.archive = archive;
        rows = paths.stream().distinct().map(Row::new).toList();
    }

    void ready(int index, ReceiptFile file, ReceiptData data, String status) {
        Row row = rows.get(index);
        row.recognition = status;
        row.file = file;
        row.bounds = data.bounds();
        row.fields[0] = data.merchant();
        row.fields[1] = Objects.toString(data.date(), "");
        row.fields[2] = data.total() == null ? "" : data.total().toPlainString();
        row.fields[3] = data.currency();
        if (file != null) search(row);
        else row.matching = "–";
        fireTableRowsUpdated(0, rows.size() - 1);
    }

    void searchAgain() {
        for (Row row : rows)
            if (row.file != null && row.selected == null) search(row);
        fireTableRowsUpdated(0, rows.size() - 1);
    }

    private void search(Row row) {
        try {
            ReceiptData data = row.data();
            row.matches = Receipts.matches(archive, data);
            row.selected = row.matches.size() == 1 ? row.matches.getFirst() : null;
            row.matching = !data.searchable() ? "Suchdaten fehlen" : switch (row.matches.size()) {
                case 0 -> "Kein Treffer";
                case 1 -> "Eindeutig";
                default -> row.matches.size() + " Treffer · bitte auswählen";
            };
            if (!row.explicitChoice) row.choice = row.selected == null ? ImportChoice.SKIP : ImportChoice.LINK;
        } catch (IllegalArgumentException | DateTimeParseException ex) {
            row.matching = validationError(ex);
        }
    }

    private static String validationError(RuntimeException ex) {
        return ex instanceof DateTimeParseException ? "Kaufdatum im Format JJJJ-MM-TT eingeben." : ex.getMessage();
    }

    void select(int index, ReceiptMatch match) {
        Row row = rows.get(index);
        Ledger.check(row.matches.contains(match), "Diese Buchung gehört nicht zu den Treffern.");
        row.selected = match;
        row.choice = ImportChoice.LINK;
        row.explicitChoice = true;
        row.matching = "Manuell gewählt";
        fireTableRowsUpdated(0, rows.size() - 1);
    }

    void clearSelection(int index) {
        Row row = rows.get(index);
        if (row.selected == null) return;
        row.selected = null;
        row.matching = "Kein Treffer gewählt";
        if (row.choice == ImportChoice.LINK) row.choice = ImportChoice.SKIP;
        row.explicitChoice = true;
        fireTableRowsUpdated(0, rows.size() - 1);
    }

    private boolean conflict(Row row) {
        return row.choice == ImportChoice.LINK && row.selected != null && rows.stream()
                .anyMatch(other -> other != row && other.choice == ImportChoice.LINK && other.selected != null
                        && other.selected.ref().equals(row.selected.ref()));
    }

    List<ReceiptArchive.Item> decisions() {
        var items = new ArrayList<ReceiptArchive.Item>();
        for (Row row : rows) {
            if (row.choice == ImportChoice.SKIP) continue;
            try {
                Ledger.check(row.file != null, "Bild noch nicht verfügbar.");
                Ledger.check(!conflict(row), "Die gewählte Buchung ist für mehrere Belege ausgewählt.");
                Ledger.check(row.choice != ImportChoice.LINK || row.selected != null, "Bitte eine passende Buchung auswählen.");
                items.add(new ReceiptArchive.Item(row.file, row.data(),
                        row.choice == ImportChoice.LINK ? row.selected.ref() : null));
            } catch (IllegalArgumentException | DateTimeParseException ex) {
                throw new IllegalArgumentException(row.path.getFileName() + " · " + validationError(ex));
            }
        }
        return List.copyOf(items);
    }

    public int getRowCount() { return rows.size(); }
    public int getColumnCount() { return HEAD.size(); }
    public String getColumnName(int col) { return HEAD.get(col); }
    public Class<?> getColumnClass(int col) { return col == 8 ? ImportChoice.class : String.class; }
    public boolean isCellEditable(int r, int c) {
        return !locked && rows.get(r).file != null && ((c >= 1 && c <= 4) || c == 8);
    }

    public Object getValueAt(int r, int c) {
        Row row = rows.get(r);
        return switch (c) {
            case 0 -> row.path.getFileName().toString();
            case 1, 2, 3, 4 -> row.fields[c - 1];
            case 5 -> Objects.toString(row.selected, "");
            case 6 -> row.recognition;
            case 7 -> conflict(row) ? "Konflikt · Buchung mehrfach gewählt" : row.matching;
            case 8 -> row.choice;
            default -> row.result.isEmpty() ? (row.choice == ImportChoice.SKIP ? "Überspringen" : "Vorgesehen") : row.result;
        };
    }

    public void setValueAt(Object value, int r, int c) {
        if (!isCellEditable(r, c)) return;
        Row row = rows.get(r);
        if (c == 8) {
            row.choice = (ImportChoice) value;
            row.explicitChoice = true;
        } else {
            String text = Objects.toString(value, "").strip();
            if (text.equals(row.fields[c - 1])) return;
            row.fields[c - 1] = text;
            row.selected = null;
            row.matches = List.of();
            row.matching = "Geändert · erneut zuordnen";
            if (row.choice == ImportChoice.LINK) {
                row.choice = ImportChoice.SKIP;
                row.explicitChoice = false;
            }
        }
        fireTableRowsUpdated(0, rows.size() - 1);
    }
}
