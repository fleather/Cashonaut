package de.homebanking;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;

record Login(UUID id, String label, String bank, String user, String customer, boolean camt) {
    @Override public String toString() { return label; }
}

record Account(String key, String label, String iban, Map<String,String> details) {
    Account { details = Map.copyOf(details); }
    @Override public String toString() { return label + "  " + (iban.isBlank() ? key : iban); }
}

enum Status { BOOKED, PENDING }

record Entry(UUID id, Status status, LocalDate booking, LocalDate valueDate, BigDecimal amount,
             String currency, String party, String iban, String purpose, String text,
             String reference, Map<String,String> details) {
    Entry {
        Objects.requireNonNull(id);
        Objects.requireNonNull(status);
        amount = amount.stripTrailingZeros();
        details = Map.copyOf(details);
    }

    Object identity() {
        if (!reference.isBlank()) return List.of(reference, amount, currency);
        return Arrays.asList(booking, valueDate, amount, currency, party, iban, purpose, text,
                details.get("End-to-End-ID"), details.get("Mandats-ID"), details.get("Kundenreferenz"),
                details.get("Gegenkonto BLZ"), details.get("Gegenkonto Nummer"), details.get("Storno"));
    }
}

record Fetch(List<Entry> entries, boolean pendingComplete) {
    Fetch { entries = List.copyOf(entries); }
}

record Ledger(UUID id, UUID login, Account account, boolean managed, List<Entry> entries) {
    Ledger { entries = List.copyOf(entries); }

    Ledger merge(Fetch fetch) {
        List<Entry> merged = new ArrayList<>();
        Map<Object,Integer> available = new HashMap<>();
        for (Entry entry : entries) {
            if (entry.status() == Status.PENDING && fetch.pendingComplete()) continue;
            merged.add(entry);
            if (entry.status() == Status.BOOKED) available.merge(entry.identity(), 1, Integer::sum);
        }
        // Consume archived occurrences one at a time, including genuine identical bookings.
        for (Entry entry : fetch.entries()) {
            if (entry.status() == Status.PENDING) {
                if (fetch.pendingComplete()) merged.add(entry);
            } else if (available.getOrDefault(entry.identity(), 0) > 0) {
                available.compute(entry.identity(), (key, count) -> count - 1);
            } else {
                merged.add(entry);
            }
        }
        return new Ledger(id, login, account, managed, merged);
    }
}

record Archive(List<Login> logins, List<Ledger> ledgers) {
    Archive { logins = List.copyOf(logins); ledgers = List.copyOf(ledgers); }
    static Archive empty() { return new Archive(List.of(), List.of()); }

    Archive configure(Login login, List<Account> offered, Set<String> selected) {
        List<Login> next = new ArrayList<>(logins);
        next.removeIf(old -> old.id().equals(login.id()));
        next.add(login);
        Map<String,Account> accounts = new LinkedHashMap<>();
        for (Account account : offered) {
            if (accounts.put(account.key(), account) != null)
                throw new IllegalArgumentException("Die Bank hat eine Kontokennung mehrfach geliefert.");
        }
        List<Ledger> updated = new ArrayList<>();
        for (Ledger ledger : ledgers) {
            Account current = ledger.login().equals(login.id()) ? accounts.remove(ledger.account().key()) : null;
            updated.add(current == null ? ledger : new Ledger(ledger.id(), login.id(), current,
                    selected.contains(current.key()), ledger.entries()));
        }
        for (Account account : accounts.values()) {
            if (selected.contains(account.key()))
                updated.add(new Ledger(UUID.randomUUID(), login.id(), account, true, List.of()));
        }
        return new Archive(next, updated);
    }

    Archive replace(Ledger updated) {
        return new Archive(logins, ledgers.stream().map(l -> l.id().equals(updated.id()) ? updated : l).toList());
    }
}
