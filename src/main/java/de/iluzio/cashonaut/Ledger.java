package de.iluzio.cashonaut;

import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.stream.Stream;

sealed interface Movement permits Entry, Transfer {
    UUID id();
    LocalDate booking();
    BigDecimal amount();
    String currency();
    String purpose();
}

record Pot(UUID id, String name, boolean archived) {
    static final UUID FREE = new UUID(0, 0);
    Pot {
        Objects.requireNonNull(id);
        Objects.requireNonNull(name);
        Ledger.check(!FREE.equals(id), "Die System-ID von Ungebunden ist reserviert.");
    }
}

record Transfer(UUID id, LocalDate booking, UUID source, UUID target, BigDecimal amount,
                String currency, String purpose) implements Movement {
    Transfer {
        Objects.requireNonNull(id);
        Objects.requireNonNull(booking);
        Objects.requireNonNull(source);
        Objects.requireNonNull(target);
        Objects.requireNonNull(purpose);
        Ledger.check(!source.equals(target), "Quelle und Ziel müssen verschieden sein.");
        Ledger.check(amount.signum() > 0, "Der Betrag muss positiv sein.");
        Ledger.check(!currency.isBlank(), "Die Kontowährung fehlt.");
        amount = amount.stripTrailingZeros();
    }
}

record BookedBalance(BigDecimal amount, String currency, Instant asOf) {
    BookedBalance {
        amount = amount.stripTrailingZeros();
        Ledger.check(!currency.isBlank(), "Währung des Kontostands fehlt.");
        Objects.requireNonNull(asOf);
    }
}

record Ledger(UUID id, UUID login, Account account, boolean managed, List<Entry> entries,
              BookedBalance balance, List<Pot> pots, Map<UUID, UUID> assignments, List<Transfer> transfers) {
    Ledger(UUID id, UUID login, Account account, boolean managed, List<Entry> entries) {
        this(id, login, account, managed, entries, null, List.of(), Map.of(), List.of());
    }

    Ledger {
        entries = List.copyOf(entries);
        pots = List.copyOf(pots);
        assignments = Map.copyOf(assignments);
        transfers = List.copyOf(transfers);
        calculate(account, balance, entries, pots, assignments, transfers);
    }

    static void check(boolean valid, String message) {
        if (!valid) throw new IllegalArgumentException(message);
    }

    private static String currency(Account account, BookedBalance balance) {
        String known = account.details().getOrDefault("Währung", "");
        return known.isBlank() && balance != null ? balance.currency() : known;
    }

    String currency() { return currency(account, balance); }

    private static Map<UUID, BigDecimal> calculate(Account account, BookedBalance balance, List<Entry> entries,
            List<Pot> pots, Map<UUID, UUID> assignments, List<Transfer> transfers) {
        String currency = currency(account, balance);
        check(balance == null || currency.equals(balance.currency()), "Kontostand in abweichender Währung.");
        Map<UUID, BigDecimal> sums = new HashMap<>();
        Set<UUID> ids = new HashSet<>(Set.of(Pot.FREE));
        for (Pot pot : pots) {
            check(ids.add(pot.id()), "Doppelte Topf-ID: " + pot.id());
            sums.put(pot.id(), BigDecimal.ZERO);
        }
        int assigned = 0;
        for (Entry entry : entries) {
            check(ids.add(entry.id()), "Doppelte Buchungs-ID: " + entry.id());
            UUID pot = assignments.get(entry.id());
            if (pot == null) continue;
            check(sums.containsKey(pot), "Zuordnung zu unbekanntem Topf: " + pot);
            check(entry.status() == Status.BOOKED, "Vormerkungen sind nicht zuordenbar.");
            check(!currency.isBlank() && currency.equals(entry.currency()), "Zuordnung nur in Kontowährung möglich.");
            sums.merge(pot, entry.amount(), BigDecimal::add);
            assigned++;
        }
        check(assigned == assignments.size(), "Zuordnung zu unbekannter Bankbuchung.");
        for (Transfer t : transfers) {
            check(ids.add(t.id()), "Doppelte Umschichtungs-ID: " + t.id());
            check(currency.equals(t.currency()), "Umschichtung in abweichender Kontowährung.");
            for (UUID end : List.of(t.source(), t.target()))
                check(Pot.FREE.equals(end) || sums.containsKey(end), "Unbekannter Topf einer Umschichtung: " + end);
            if (!Pot.FREE.equals(t.source())) sums.merge(t.source(), t.amount().negate(), BigDecimal::add);
            if (!Pot.FREE.equals(t.target())) sums.merge(t.target(), t.amount(), BigDecimal::add);
        }
        for (Pot pot : pots)
            check(!pot.archived() || sums.get(pot.id()).signum() == 0,
                    "Nur Töpfe mit Saldo null dürfen archiviert sein: " + pot.name());
        if (balance != null) {
            BigDecimal bound = sums.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
            sums.put(Pot.FREE, balance.amount().subtract(bound));
        }
        return sums;
    }

    Map<UUID, BigDecimal> balances() {
        return calculate(account, balance, entries, pots, assignments, transfers);
    }

    List<Movement> history() {
        return Stream.<Movement>concat(entries.stream(), transfers.stream()).sorted(Comparator.comparing(Movement::booking,
                Comparator.nullsLast(Comparator.reverseOrder()))).toList();
    }

    Pot pot(UUID id) {
        return pots.stream().filter(p -> p.id().equals(id)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Unbekannter Geldtopf: " + id));
    }

    boolean active(UUID id) { return Pot.FREE.equals(id) || !pot(id).archived(); }

    private void requireActive(UUID id) {
        check(active(id), "Dieser Eintrag betrifft einen archivierten Geldtopf.");
    }

    Ledger configure(Account updated, boolean selected) {
        var fields = updated.details();
        if (fields.getOrDefault("Währung", "").isBlank() && !currency().isBlank()) {
            fields = new HashMap<>(fields);
            fields.put("Währung", currency());
        }
        return withAccount(new Account(updated.key(), updated.bankName(), updated.iban(), fields,
                account.customName(), account.tabColor()), selected);
    }

    Ledger editSettings(String displayName, String tabColor, boolean selected) {
        String name = displayName.strip();
        if (name.equals(account.label())) name = account.customName();
        return withAccount(new Account(account.key(), account.bankName(), account.iban(), account.details(),
                name, tabColor), selected);
    }

    private Ledger withAccount(Account updated, boolean selected) {
        if (updated.equals(account) && selected == managed) return this;
        return new Ledger(id, login, updated, selected, entries, balance, pots, assignments, transfers);
    }

    private Ledger local(List<Pot> definitions, Map<UUID, UUID> links, List<Transfer> movements) {
        return new Ledger(id, login, account, managed, entries, balance, definitions, links, movements);
    }

    Ledger createPot(String name) {
        var next = new ArrayList<>(pots);
        next.add(new Pot(UUID.randomUUID(), name, false));
        return local(next, assignments, transfers);
    }

    Ledger renamePot(UUID id, String name) { return changePot(new Pot(id, name, false)); }

    Ledger archivePot(UUID id) { return changePot(new Pot(id, pot(id).name(), true)); }

    private Ledger changePot(Pot changed) {
        requireActive(changed.id());
        return local(pots.stream().map(p -> p.id().equals(changed.id()) ? changed : p).toList(), assignments, transfers);
    }

    Ledger assign(UUID entryId, UUID target) {
        Entry entry = entries.stream().filter(e -> e.id().equals(entryId)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Bankbuchung fehlt."));
        check(entry.status() == Status.BOOKED, "Vormerkungen sind nicht zuordenbar.");
        requireActive(assignments.getOrDefault(entryId, Pot.FREE));
        requireActive(target);
        var links = new HashMap<>(assignments);
        if (Pot.FREE.equals(target)) links.remove(entryId);
        else links.put(entryId, target);
        return local(pots, links, transfers);
    }

    private void requireEditable(Transfer transfer) {
        requireActive(transfer.source());
        requireActive(transfer.target());
    }

    Ledger addTransfer(Transfer transfer) {
        requireEditable(transfer);
        var next = new ArrayList<>(transfers);
        next.add(transfer);
        return local(pots, assignments, next);
    }

    Ledger editTransfer(Transfer replacement) {
        requireEditable(replacement);
        return replaceTransfer(replacement.id(), replacement);
    }

    Ledger deleteTransfer(UUID id) { return replaceTransfer(id, null); }

    private Ledger replaceTransfer(UUID id, Transfer replacement) {
        var next = new ArrayList<>(transfers);
        for (int i = 0; i < next.size(); i++) {
            if (next.get(i).id().equals(id)) {
                requireEditable(next.get(i));
                if (replacement == null) next.remove(i);
                else next.set(i, replacement);
                return local(pots, assignments, next);
            }
        }
        throw new IllegalArgumentException("Umschichtung fehlt.");
    }

    Ledger attachReceipt(UUID booking, String filename) {
        check(managed, "Das Konto ist nicht aktiv.");
        var updated = new ArrayList<>(entries);
        for (int i = 0; i < updated.size(); i++) {
            Entry entry = updated.get(i);
            if (entry.id().equals(booking)) {
                updated.set(i, entry.withReceipt(filename));
                return new Ledger(id, login, account, managed, updated, balance, pots, assignments, transfers);
            }
        }
        throw new IllegalArgumentException("Bankbuchung fehlt.");
    }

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
        BookedBalance latest = balance;
        BookedBalance incoming = fetch.balance();
        if (incoming != null && (currency().isBlank() || currency().equals(incoming.currency()))
                && (balance == null || !incoming.asOf().isBefore(balance.asOf()))) latest = incoming;
        return new Ledger(id, login, account, managed, merged, latest, pots, assignments, transfers);
    }
}
