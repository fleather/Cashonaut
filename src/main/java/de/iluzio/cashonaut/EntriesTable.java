package de.iluzio.cashonaut;

import java.util.*;
import javax.swing.table.AbstractTableModel;

final class EntriesTable extends AbstractTableModel {
    enum Field {
        DATE("Buchungsdatum"), RECEIPT("Beleg"), POT("Topf"), TYPE("Vorgang"), AMOUNT("Betrag"),
        POT_AMOUNT("Topfbetrag"), CURRENCY("Währung"), VALUE_DATE("Wertstellung"), PARTY("Gegenpartei"),
        IBAN("Gegen-IBAN"), PURPOSE("Verwendungszweck"), TEXT("Buchungstext"), STATUS("Status");

        final String title;
        Field(String title) { this.title = title; }
        String id() { return "core:" + name(); }
    }

    private static final List<Field> WITH_POTS = Arrays.stream(Field.values()).filter(f -> f != Field.STATUS).toList();
    private static final List<Field> WITHOUT_POTS = List.of(Field.DATE, Field.RECEIPT, Field.VALUE_DATE,
            Field.AMOUNT, Field.CURRENCY, Field.PARTY, Field.IBAN, Field.PURPOSE, Field.TEXT, Field.STATUS);
    private final List<Field> fields;
    private final List<String> details;
    private BookingColumnStyle[] styles;

    final List<Movement> rows;
    private final Ledger ledger;
    private final PotNames names;

    EntriesTable(Ledger ledger, PotNames names) {
        this.ledger = ledger;
        this.names = names;
        rows = BookingOrder.display(ledger);
        boolean withPots = names.active().size() > 1 || !ledger.transfers().isEmpty() || !ledger.assignments().isEmpty();
        fields = withPots ? WITH_POTS : WITHOUT_POTS;
        details = ledger.entries().stream().flatMap(e -> e.details().keySet().stream()).distinct().sorted().toList();
    }

    static Map<String,String> columnCatalog(Archive archive) {
        var catalog = new LinkedHashMap<String,String>();
        for (Field field : Field.values()) catalog.put(field.id(), field.title);
        archive.ledgers().stream().flatMap(l -> l.entries().stream()).flatMap(e -> e.details().keySet().stream())
                .distinct().sorted().forEach(name -> catalog.put(bankId(name), name + " (Bankfeld)"));
        return catalog;
    }

    static String bankId(String name) { return "bank:" + name; }

    String columnId(int c) {
        return c < fields.size() ? fields.get(c).id() : bankId(getColumnName(c));
    }

    void setColumnStyles(Map<String,BookingColumnStyle> configured) {
        styles = new BookingColumnStyle[getColumnCount()];
        for (int c = 0; c < styles.length; c++)
            styles[c] = configured.getOrDefault(columnId(c), BookingColumnStyle.DEFAULT);
    }

    BookingColumnStyle style(int c) { return styles == null ? BookingColumnStyle.DEFAULT : styles[c]; }

    boolean isField(int c, Field field) { return c < fields.size() && fields.get(c) == field; }

    public int getRowCount() { return rows.size(); }
    public int getColumnCount() { return fields.size() + details.size(); }
    public String getColumnName(int c) {
        return c < fields.size() ? fields.get(c).title : details.get(c - fields.size());
    }

    boolean isAmountColumn(int c) {
        if (c < fields.size()) return fields.get(c) == Field.AMOUNT || fields.get(c) == Field.POT_AMOUNT;
        String name = getColumnName(c);
        return switch (name) {
            case "Betrag", "Topfbetrag", "Saldo", "Originalbetrag", "Gebühr", "Gegenkonto Limit" -> true;
            default -> details.contains(name + " Währung");
        };
    }

    public Object getValueAt(int r, int c) {
        Movement movement = rows.get(r);
        if (c >= fields.size()) return movement instanceof Entry e ? e.details().get(getColumnName(c)) : null;
        Field field = fields.get(c);
        if (field == Field.DATE) return movement.booking();
        if (field == Field.PURPOSE) return movement.purpose();
        if (movement instanceof Transfer t) return switch (field) {
            case POT -> names.get(t.source()) + " → " + names.get(t.target());
            case TYPE -> "Umschichtung";
            case POT_AMOUNT -> PotTable.money(t.amount(), t.currency());
            default -> null;
        };
        Entry e = (Entry) movement;
        return switch (field) {
            case RECEIPT -> e.receipt().isEmpty() ? null : "Beleg";
            case POT -> e.status() == Status.PENDING ? null :
                    names.get(ledger.assignments().getOrDefault(e.id(), Pot.FREE)).label();
            case STATUS -> e.status();
            case TYPE -> e.status() == Status.PENDING ? "Vorgemerkt" : "Bankbuchung";
            case VALUE_DATE -> e.valueDate();
            case AMOUNT -> e.amount().toPlainString();
            case CURRENCY -> e.currency();
            case PARTY -> e.party();
            case IBAN -> e.iban();
            case TEXT -> e.text();
            default -> null;
        };
    }
}
