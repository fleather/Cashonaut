package de.iluzio.cashonaut;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.*;
import java.util.function.BiPredicate;
import static de.iluzio.cashonaut.CsvProfile.Field.*;

final class CsvImport {
    enum State {
        NEW("Neu"), KNOWN("Bereits vorhanden"), REVIEW("Mögliche Dublette"), INVALID("Fehler");
        final String label;
        State(String label) { this.label = label; }
        public String toString() { return label; }
    }

    record Row(int line, Entry entry, List<Entry> candidates, State state, String error) {}
    private record Key(LocalDate date, BigDecimal amount, String currency) {
        Key(Entry e) { this(e.booking(), e.amount(), e.currency()); }
    }

    private static final String PROFILE = "CSV-Importprofil";
    private static final String CONFIRMED = "HBCI-Abgleich";

    static boolean fromCsv(Entry e) { return e.details().containsKey(PROFILE); }

    static boolean pendingMatch(Entry e) {
        return fromCsv(e) && !e.details().containsKey(CONFIRMED);
    }

    static boolean fits(byte[] bytes, CsvProfile profile) {
        try {
            var rows = CsvSample.read(bytes, profile.charset(), profile.separator(), profile.quote());
            return rows.size() >= profile.header() && rows.get(profile.header() - 1).equals(profile.headers());
        } catch (IOException ex) { return false; }
    }

    static List<Row> read(byte[] bytes, CsvProfile profile, Ledger ledger) throws IOException {
        profile.validate();
        var rows = CsvSample.read(bytes, profile.charset(), profile.separator(), profile.quote());
        Ledger.check(rows.size() >= profile.first() && rows.get(profile.header() - 1).equals(profile.headers()),
                "Die Kopfzeile oder der Datenbeginn passt nicht zum gewählten Profil.");
        var result = new ArrayList<Row>();
        for (int i = profile.first() - 1; i < rows.size(); i++) {
            var row = rows.get(i);
            if (row.stream().allMatch(String::isBlank)) continue;
            try {
                Entry entry = convert(profile, row, ledger.currency());
                result.add(new Row(i + 1, entry, List.of(), State.NEW, ""));
            } catch (IllegalArgumentException | DateTimeParseException ex) {
                result.add(new Row(i + 1, null, List.of(), State.INVALID, ex.getMessage()));
            }
        }
        Ledger.check(!result.isEmpty(), "Die Datei enthält keine Buchungen.");
        var available = index(ledger.entries());
        // Reserve exact occurrences before matching less complete bank records.
        for (boolean exact : List.of(true, false)) {
            for (int i = 0; i < result.size(); i++) {
                Row row = result.get(i);
                if (row.state() != State.NEW) continue;
                var candidates = available.get(new Key(row.entry()));
                if (candidates == null || candidates.isEmpty()) continue;
                Entry found = take(candidates, row.entry(), (a, b) -> same(a, b, exact));
                if (found != null) result.set(i, new Row(row.line(), row.entry(), List.of(found), State.KNOWN, ""));
            }
        }
        for (int i = 0; i < result.size(); i++) {
            Row row = result.get(i);
            if (row.state() != State.NEW) continue;
            var candidates = available.get(new Key(row.entry()));
            if (candidates != null && !candidates.isEmpty())
                result.set(i, new Row(row.line(), row.entry(), List.copyOf(candidates), State.REVIEW, ""));
        }
        return List.copyOf(result);
    }

    private static Entry convert(CsvProfile profile, List<String> row, String accountCurrency) {
        var data = profile.interpret(row);
        String status = data.getOrDefault(STATUS.label, "").toLowerCase(Locale.ROOT);
        Ledger.check(Set.of("", "gebucht", "booked", "book", "ausgeführt", "abgeschlossen").contains(status),
                "Kein bestätigter Buchungsstatus – " + status);
        String unit = data.getOrDefault(UNIT.label, "").toUpperCase(Locale.ROOT);
        if (unit.equals("€")) unit = "EUR";
        if (unit.isBlank()) {
            String title = profile.headers().get(profile.fields().indexOf(AMOUNT)).toUpperCase(Locale.ROOT);
            unit = title.contains("€") || title.contains("EUR") ? "EUR" : accountCurrency;
        }
        Ledger.check(unit.matches("[A-Z]{3}"), "Währung fehlt oder ist ungültig.");
        Ledger.check(accountCurrency.isBlank() || accountCurrency.equals(unit), "Abweichende Kontowährung – " + unit);
        var details = new LinkedHashMap<String,String>();
        details.put(PROFILE, profile.name());
        data.forEach((name, value) -> {
            if (name.startsWith("CSV · ") && !value.isEmpty()) details.put(name, value);
        });
        String valueDate = data.get(VALUE.label);
        return new Entry(UUID.randomUUID(), Status.BOOKED, LocalDate.parse(data.get(DATE.label)),
                valueDate == null ? null : LocalDate.parse(valueDate), new BigDecimal(data.get(AMOUNT.label)), unit,
                data.getOrDefault(PARTY.label, ""), data.getOrDefault(IBAN.label, ""),
                data.getOrDefault(PURPOSE.label, ""), data.getOrDefault(TEXT.label, ""), "", details);
    }

    private static Map<Key,List<Entry>> index(List<Entry> entries) {
        var result = new HashMap<Key,List<Entry>>();
        for (Entry e : entries)
            if (e.status() == Status.BOOKED) result.computeIfAbsent(new Key(e), k -> new ArrayList<>()).add(e);
        return result;
    }

    private static String normalize(String text) {
        return text.replaceAll("(?U)\\s+", "").toLowerCase(Locale.ROOT);
    }

    private static boolean same(Entry a, Entry b, boolean exact) {
        for (String key : List.of("Bankreferenz", "Umsatz-ID", "End-to-End-ID", "Kundenreferenz")) {
            String left = a.details().getOrDefault("CSV · " + key, a.details().get(key));
            String right = b.details().getOrDefault("CSV · " + key, b.details().get(key));
            if (left != null && right != null && !left.isBlank() && !right.isBlank() && !left.equals(right)) return false;
        }
        if (exact) {
            if (!Objects.equals(a.valueDate(), b.valueDate()) || !a.party().equals(b.party())
                    || !a.iban().equals(b.iban()) || !a.purpose().equals(b.purpose()) || !a.text().equals(b.text()))
                return false;
            if (pendingMatch(a) && pendingMatch(b)) {
                var left = new HashMap<>(a.details());
                var right = new HashMap<>(b.details());
                left.remove(PROFILE);
                right.remove(PROFILE);
                return left.equals(right);
            }
            return !a.iban().isBlank() || !a.party().isBlank() || !a.purpose().isBlank();
        }
        if (pendingMatch(a) && pendingMatch(b)) return false;
        if (a.valueDate() != null && b.valueDate() != null && !a.valueDate().equals(b.valueDate())) return false;
        boolean iban = !a.iban().isBlank() && !b.iban().isBlank();
        if (iban && !normalize(a.iban()).equals(normalize(b.iban()))) return false;
        boolean party = !a.party().isBlank() && normalize(a.party()).equals(normalize(b.party()));
        boolean purpose = !a.purpose().isBlank() && normalize(a.purpose()).equals(normalize(b.purpose()));
        return (purpose && (iban || party)) || (iban && party && a.purpose().isBlank() && b.purpose().isBlank());
    }

    private static Entry take(List<Entry> candidates, Entry entry, BiPredicate<Entry,Entry> match) {
        for (var it = candidates.iterator(); it.hasNext();) {
            Entry candidate = it.next();
            if (match.test(candidate, entry)) {
                it.remove();
                return candidate;
            }
        }
        return null;
    }

    static void reconcile(List<Entry> old, List<Entry> incoming, Entry[] matches, Set<UUID> matched,
                          BiPredicate<Entry,Entry> confirm) {
        var available = index(old.stream().filter(CsvImport::pendingMatch).toList());
        if (available.isEmpty()) return;
        var rules = List.<BiPredicate<Entry,Entry>>of((a,b) -> same(a,b,true), (a,b) -> same(a,b,false), confirm);
        for (var rule : rules) {
            for (int i = 0; i < incoming.size(); i++) {
                Entry bank = incoming.get(i);
                if (matches[i] != null || bank.status() != Status.BOOKED) continue;
                var candidates = available.get(new Key(bank));
                if (candidates == null) continue;
                Entry csv = take(candidates, bank, rule);
                if (csv == null) continue;
                var details = new HashMap<>(csv.details());
                details.putAll(bank.details());
                details.put(CONFIRMED, "Ja");
                matches[i] = new Entry(csv.id(), Status.BOOKED, bank.booking(), bank.valueDate(),
                        bank.amount(), bank.currency(), bank.party(), bank.iban(), bank.purpose(), bank.text(),
                        bank.reference(), details, csv.receipt());
                matched.add(csv.id());
            }
        }
    }

    static Ledger append(Ledger ledger, List<Row> rows, List<Entry> additions, CsvProfile.Order order) {
        if (additions.isEmpty()) return ledger;
        int direction = BookingOrder.dateDirection(ledger.entries());
        if (direction == 0) direction = BookingOrder.balanceDirection(ledger.entries().stream()
                .filter(e -> e.status() == Status.BOOKED).toList());
        if (direction == 0) direction = 1;
        boolean descending = order == CsvProfile.Order.DESC
                || order == CsvProfile.Order.UNKNOWN && BookingOrder.dateDirection(
                        rows.stream().map(Row::entry).filter(Objects::nonNull).toList()) < 0;
        // A shared booking anchors earlier CSV rows on the same day. The stable date
        // sort then places entire days without changing the order of existing entries.
        var selected = new HashSet<>(additions);
        var before = new HashMap<UUID,List<Entry>>();
        var pending = new ArrayList<Entry>();
        for (Row row : descending == (direction < 0) ? rows : rows.reversed()) {
            if (selected.contains(row.entry())) pending.add(row.entry());
            else if (row.state() == State.KNOWN && !pending.isEmpty()) {
                before.put(row.candidates().getFirst().id(), pending);
                pending = new ArrayList<>();
            }
        }
        var entries = new ArrayList<Entry>();
        for (Entry entry : ledger.entries()) {
            entries.addAll(before.getOrDefault(entry.id(), List.of()));
            entries.add(entry);
        }
        entries.addAll(pending);
        BookingOrder.sortDays(entries, direction);
        return new Ledger(ledger.id(), ledger.login(), ledger.account(), ledger.managed(), entries,
                ledger.balance(), ledger.pots(), ledger.assignments(), ledger.transfers());
    }
}
