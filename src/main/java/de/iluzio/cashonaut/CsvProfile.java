package de.iluzio.cashonaut;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.*;
import java.util.*;

record CsvProfile(String name, String charset, char separator, String quote, int header, int first,
                  String dateFormat, char decimal, Order order, List<String> headers, List<Field> fields) {
    enum Order {
        DESC("Neueste zuerst"), ASC("Älteste zuerst"), UNKNOWN("Unbestimmt");
        private final String label;
        Order(String label) { this.label = label; }
        public String toString() { return label; }
    }

    enum Field {
        DATE("Buchungsdatum"), VALUE("Wertstellung"), AMOUNT("Betrag"), UNIT("Währung"),
        PARTY("Gegenpartei"), PAYER("Zahler bei Eingang"), PAYEE("Empfänger bei Ausgang"),
        IBAN("Gegen-IBAN"), PURPOSE("Verwendungszweck"), TEXT("Buchungstext"),
        STATUS("Status"), EXTRA("Zusätzliches Bankfeld"), IGNORE("Ignorieren");

        final String label;
        Field(String label) { this.label = label; }
        public String toString() { return label; }

        static Field guess(String title) {
            String key = title.toLowerCase(Locale.ROOT).replaceAll("[^a-zäöü]", "");
            return switch (key) {
                case "datum", "buchungsdatum", "buchungstag", "bookingdate", "date" -> DATE;
                case "wertstellung", "valuta", "valutadatum", "wertstellungsdatum", "valuedate" -> VALUE;
                case "betrag", "betrageur", "betragineur", "umsatz", "amount", "betragineuro" -> AMOUNT;
                case "währung", "waehrung", "currency", "whrg" -> UNIT;
                case "gegenpartei", "auftraggeberempfänger", "empfängerauftraggeber",
                     "begünstigterzahlungspflichtiger", "zahlungspflichtigerzahlungsempfängerin", "name" -> PARTY;
                case "zahlungspflichtige", "zahlungspflichtiger", "zahler", "auftraggeber", "payer" -> PAYER;
                case "zahlungsempfänger", "zahlungsempfängerin", "empfänger", "begünstigter", "payee" -> PAYEE;
                case "iban", "gegeniban", "gegenkontoiban", "kontonummeriban" -> IBAN;
                case "verwendungszweck", "zweck", "purpose" -> PURPOSE;
                case "buchungstext", "umsatztyp", "buchungsart", "text" -> TEXT;
                case "status", "buchungsstatus" -> STATUS;
                case "" -> IGNORE;
                default -> EXTRA;
            };
        }
    }

    CsvProfile {
        headers = List.copyOf(headers);
        fields = List.copyOf(fields);
    }

    public String toString() { return name; }

    void validate() {
        Ledger.check(!name.isBlank(), "Bitte einen Profilnamen eingeben.");
        Ledger.check(first > header && header > 0, "Die Daten müssen nach der Kopfzeile beginnen.");
        Ledger.check(headers.size() == fields.size() && fields.containsAll(List.of(Field.DATE, Field.AMOUNT)),
                "Bitte Buchungsdatum und Betrag zuordnen.");
        var used = new HashSet<Field>();
        var extras = new HashSet<String>();
        for (int i = 0; i < fields.size(); i++) {
            Field field = fields.get(i);
            if (field == Field.IGNORE) continue;
            if (field == Field.EXTRA)
                Ledger.check(!headers.get(i).isBlank() && extras.add(headers.get(i)), "Bankfelder brauchen eindeutige Namen.");
            else Ledger.check(used.add(field), "Mehrfach zugeordnet – " + field);
        }
        Ledger.check(!used.contains(Field.PARTY) || !(used.contains(Field.PAYER) || used.contains(Field.PAYEE)),
                "Bitte entweder Gegenpartei oder Zahler und Empfänger zuordnen.");
    }

    static DateTimeFormatter formatter(String pattern) {
        return DateTimeFormatter.ofPattern(pattern.replace('y', 'u'), Locale.ROOT)
                .withResolverStyle(ResolverStyle.STRICT);
    }

    static BigDecimal amount(String raw, char decimal) {
        String value = raw.strip().replaceFirst("(?i)\\s*(?:€|EUR)$", "").strip();
        String group = decimal == ',' ? "\\." : ",";
        String fraction = decimal == ',' ? "," : "\\.";
        if (!value.matches("[+-]?(?:\\d+|\\d{1,3}(?:" + group + "\\d{3})+)(?:" + fraction + "\\d+)?"))
            throw new IllegalArgumentException("Ungültiger Betrag");
        return new BigDecimal(value.replace(decimal == ',' ? "." : ",", "").replace(',', '.'));
    }

    private String value(List<String> row, Field field) {
        int index = fields.indexOf(field);
        return index < 0 ? "" : row.get(index).strip();
    }

    Map<String,String> interpret(List<String> row) {
        Ledger.check(row.size() == fields.size(), "Abweichende Spaltenzahl");
        var result = new LinkedHashMap<String,String>();
        var amount = amount(value(row, Field.AMOUNT), decimal);
        var date = formatter(dateFormat);
        for (int i = 0; i < row.size(); i++) {
            Field field = fields.get(i);
            String raw = row.get(i).strip();
            switch (field) {
                case IGNORE -> { }
                case EXTRA -> result.put("CSV · " + headers.get(i), raw);
                case AMOUNT -> result.put(field.label, amount.toPlainString());
                case DATE, VALUE -> {
                    if (field == Field.DATE || !raw.isEmpty())
                        result.put(field.label, LocalDate.parse(raw, date).toString());
                }
                case PAYER, PAYEE -> {
                    if (field == (amount.signum() < 0 ? Field.PAYEE : Field.PAYER))
                        result.put(Field.PARTY.label, raw);
                }
                default -> result.put(field.label, raw);
            }
        }
        return result;
    }
}
