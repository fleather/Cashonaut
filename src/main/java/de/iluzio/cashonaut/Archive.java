package de.iluzio.cashonaut;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;

record Login(UUID id, String label, String bank, String user, String customer, boolean camt, String tanMedium) {
    Login(UUID id, String label, String bank, String user, String customer, boolean camt) {
        this(id, label, bank, user, customer, camt, "");
    }

    Login {
        tanMedium = tanMedium.strip();
    }

    @Override public String toString() { return label; }
}

record Account(String key, String bankName, String iban, Map<String,String> details, String customName, String tabColor) {
    static final String DEFAULT_TAB_COLOR = "#3F51B5";
    Account(String key, String bankName, String iban, Map<String,String> details) {
        this(key, bankName, iban, details, "", DEFAULT_TAB_COLOR);
    }
    Account {
        details = Map.copyOf(details);
        tabColor = tabColor.strip();
        Ledger.check(tabColor.matches("#[0-9a-fA-F]{6}"),
                "Bitte die Reiterfarbe für „" + (customName.isEmpty() ? bankName : customName) + "“ als #RRGGBB eingeben.");
        tabColor = tabColor.toUpperCase(Locale.ROOT);
    }
    String label() { return customName.isEmpty() ? bankName : customName; }
    @Override public String toString() { return label() + "  " + (iban.isBlank() ? key : iban); }
}

enum Status { BOOKED, PENDING }

record Entry(UUID id, Status status, LocalDate booking, LocalDate valueDate, BigDecimal amount,
             String currency, String party, String iban, String purpose, String text,
             String reference, Map<String,String> details, String receipt) implements Movement {
    Entry(UUID id, Status status, LocalDate booking, LocalDate valueDate, BigDecimal amount, String currency,
          String party, String iban, String purpose, String text, String reference, Map<String,String> details) {
        this(id, status, booking, valueDate, amount, currency, party, iban, purpose, text, reference, details, "");
    }

    Entry withReceipt(String filename) {
        Ledger.check(receipt.isEmpty(), "Die Bankbuchung hat bereits einen Beleg.");
        Ledger.check(!filename.isBlank(), "Der Belegdateiname fehlt.");
        return new Entry(id, status, booking, valueDate, amount, currency, party, iban, purpose, text,
                reference, details, filename);
    }

    Entry {
        Objects.requireNonNull(id);
        Objects.requireNonNull(status);
        amount = amount.stripTrailingZeros();
        details = Map.copyOf(details);
        if (!receipt.isEmpty()) {
            Ledger.check(status == Status.BOOKED, "Nur endgültige Bankbuchungen dürfen Belege haben.");
            Receipts.checkFilename(receipt);
        }
    }

    Object identity() {
        if (!reference.isBlank()) return List.of(reference, amount, currency);
        return Arrays.asList(booking, valueDate, amount, currency, party, iban, purpose, text,
                details.get("End-to-End-ID"), details.get("Mandats-ID"), details.get("Kundenreferenz"),
                details.get("Gegenkonto BLZ"), details.get("Gegenkonto Nummer"), details.get("Storno"));
    }
}

record Fetch(List<Entry> entries, boolean pendingComplete, BookedBalance balance) {
    Fetch(List<Entry> entries, boolean pendingComplete) { this(entries, pendingComplete, null); }
    Fetch { entries = List.copyOf(entries); }
}

record Archive(List<Login> logins, List<Ledger> ledgers) {
    Archive {
        logins = List.copyOf(logins);
        ledgers = List.copyOf(ledgers);
        Set<UUID> localIds = new HashSet<>();
        Set<String> filenames = new HashSet<>();
        for (Ledger ledger : ledgers) {
            for (Entry entry : ledger.entries())
                if (!entry.receipt().isEmpty())
                    Ledger.check(filenames.add(entry.receipt().toLowerCase(Locale.ROOT)), "Beleg mehrfach verknüpft: " + entry.receipt());
            for (Pot pot : ledger.pots())
                Ledger.check(localIds.add(pot.id()), "Topf-ID in mehreren Konten: " + pot.id());
            for (Transfer transfer : ledger.transfers())
                Ledger.check(localIds.add(transfer.id()), "Mehrfach verwendete Umschichtungs-ID: " + transfer.id());
        }
    }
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
            updated.add(current == null ? ledger : ledger.configure(current, selected.contains(current.key())));
        }
        for (Account account : accounts.values()) {
            updated.add(new Ledger(UUID.randomUUID(), login.id(), account, selected.contains(account.key()), List.of()));
        }
        return new Archive(next, updated);
    }

    Archive replace(Ledger updated) {
        return new Archive(logins, ledgers.stream().map(l -> l.id().equals(updated.id()) ? updated : l).toList());
    }
}
