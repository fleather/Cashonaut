package de.iluzio.cashonaut;

import java.util.*;
import javax.swing.table.AbstractTableModel;

final class EntriesTable extends AbstractTableModel {
    static final int RECEIPT_COLUMN = 1;
    private final List<String> columns;
    private final int extraStart;

    final List<Movement> rows;
    private final Ledger ledger;
    private final PotNames names;

    EntriesTable(Ledger ledger, PotNames names) {
        this.ledger = ledger;
        this.names = names;
        rows = ledger.history();
        boolean withPots = names.active().size() > 1 || !ledger.transfers().isEmpty() || !ledger.assignments().isEmpty();
        columns = new ArrayList<>(withPots ?
                List.of("Buchungsdatum", "Topf", "Vorgang", "Betrag", "Topfbetrag", "Währung", "Wertstellung") :
                List.of("Buchungsdatum", "Wertstellung", "Betrag", "Währung"));
        columns.addAll(List.of("Gegenpartei", "Gegen-IBAN", "Verwendungszweck", "Buchungstext"));
        if (!withPots) columns.add("Status");
        columns.add(RECEIPT_COLUMN, "Beleg");
        extraStart = columns.size();
        ledger.entries().stream().flatMap(e -> e.details().keySet().stream()).distinct().sorted().forEach(columns::add);
    }

    public int getRowCount() { return rows.size(); }
    public int getColumnCount() { return columns.size(); }
    public String getColumnName(int c) { return columns.get(c); }
    boolean isAmountColumn(int c) {
        String name = columns.get(c);
        return switch (name) {
            case "Betrag", "Topfbetrag", "Saldo", "Originalbetrag", "Gebühr", "Gegenkonto Limit" -> true;
            default -> c >= extraStart && columns.contains(name + " Währung");
        };
    }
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
            case "Beleg" -> e.receipt().isEmpty() ? null : "Beleg";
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
