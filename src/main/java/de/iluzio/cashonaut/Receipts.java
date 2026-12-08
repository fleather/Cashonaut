package de.iluzio.cashonaut;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;

record ReceiptData(String merchant, LocalDate date, BigDecimal total, String currency, ReceiptBounds bounds) {
    static final ReceiptData EMPTY = new ReceiptData("", null, null, "", null);

    ReceiptData {
        merchant = merchant.strip();
        currency = currency.strip().toUpperCase(Locale.ROOT);
        Ledger.check(currency.isEmpty() || currency.matches("[A-Z]{3}"), "Währung als dreistelligen Code eingeben (z. B. EUR).");
    }

    static ReceiptData parse(String merchant, String date, String total, String currency, ReceiptBounds bounds) {
        return new ReceiptData(merchant, date.isBlank() ? null : LocalDate.parse(date.strip()),
                amount(total), currency, bounds);
    }

    private static BigDecimal amount(String total) {
        String decimal = total.strip().replace(',', '.');
        Ledger.check(decimal.isEmpty() || decimal.matches("[+-]?[0-9]{1,30}([.][0-9]{1,16})?"),
                "Gesamtbetrag ohne Tausendertrennzeichen eingeben (z. B. 42,85).");
        return decimal.isEmpty() ? null : new BigDecimal(decimal);
    }

    static ReceiptData extracted(String merchant, String date, String total, String currency, ReceiptBounds bounds) {
        LocalDate parsedDate;
        try { parsedDate = LocalDate.parse(date.strip()); }
        catch (java.time.format.DateTimeParseException ex) { parsedDate = null; }
        BigDecimal parsedTotal;
        try { parsedTotal = amount(total); }
        catch (IllegalArgumentException ex) { parsedTotal = null; }
        return new ReceiptData(merchant, parsedDate, parsedTotal,
                currency.strip().matches("[A-Za-z]{3}") ? currency : "", bounds);
    }

    boolean searchable() { return date != null && total != null && !currency.isEmpty(); }
}

record BookingRef(UUID ledgerId, UUID entryId) {}

record ReceiptMatch(BookingRef ref, Account account, Entry entry, int score) {
    @Override public String toString() {
        return account + " · " + entry.booking() + " · " + PotTable.money(entry.amount(), entry.currency())
                + " · " + entry.party() + " · " + entry.purpose()
                + " · " + (entry.reference().isBlank() ? entry.id() : entry.reference());
    }
}

final class Receipts {
    static void checkFilename(String name) {
        Ledger.check(name.matches("(?iu)[\\p{L}\\p{N}_. -]+\\.(jpe?g|png)") && !name.startsWith("."),
                "Ungültiger Belegdateiname: " + name);
    }

    private static String words(String text) {
        return Normalizer.normalize(text.toLowerCase(Locale.ROOT), Normalizer.Form.NFKD)
                .replaceAll("\\p{M}+", "").replace("ß", "ss").replaceAll("[^\\p{L}\\p{N}]+", " ").strip();
    }

    static List<ReceiptMatch> matches(Archive archive, ReceiptData data) {
        if (!data.searchable()) return List.of();
        String merchant = words(data.merchant());
        List<ReceiptMatch> matches = new ArrayList<>();
        for (Ledger ledger : archive.ledgers()) {
            if (!ledger.managed()) continue;
            for (Entry entry : ledger.entries()) {
                if (entry.status() != Status.BOOKED || !entry.receipt().isEmpty() || entry.booking() == null
                        || !entry.currency().equals(data.currency()) || entry.amount().negate().compareTo(data.total()) != 0)
                    continue;
                long days = ChronoUnit.DAYS.between(data.date(), entry.booking());
                if (days < 0 || days > 7) continue;
                String bankText = " " + words(entry.party() + " " + entry.purpose()) + " ";
                int score = 7 - (int) days;
                if (!merchant.isEmpty()) {
                    for (String word : new HashSet<>(List.of(merchant.split(" "))))
                        if (bankText.contains(" " + word + " ")) score += 8;
                }
                matches.add(new ReceiptMatch(new BookingRef(ledger.id(), entry.id()), ledger.account(), entry, score));
            }
        }
        // Ranking helps the user compare candidates. Only a sole candidate is preselected.
        matches.sort(Comparator.comparingInt(ReceiptMatch::score).reversed());
        return List.copyOf(matches);
    }
}
