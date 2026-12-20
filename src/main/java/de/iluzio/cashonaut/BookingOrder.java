package de.iluzio.cashonaut;

import java.time.LocalDate;
import java.math.BigDecimal;
import java.util.*;
import java.util.function.Function;

final class BookingOrder {
    private BookingOrder() {}

    static List<Entry> merge(List<Entry> archive, Fetch fetch, java.util.function.BiPredicate<Entry,Entry> confirm) {
        var old = archive.stream().filter(e -> e.status() == Status.BOOKED || !fetch.pendingComplete()).toList();
        var incoming = fetch.entries().stream().filter(e -> e.status() == Status.BOOKED || fetch.pendingComplete()).toList();
        int direction = 0;
        if (old.stream().anyMatch(CsvImport::fromCsv)) {
            direction = Integer.signum(dateDirection(incoming));
            int previous = Integer.signum(dateDirection(old));
            if (direction == 0) direction = previous;
            if (direction * previous < 0) old = old.reversed();
        }
        Entry[] matches = new Entry[incoming.size()];
        Set<UUID> matched = new HashSet<>();
        // Otherwise identical purchases can have distinct running balances. Reserve those
        // exact matches before consuming the remaining occurrences of the same identity.
        match(old, incoming, matches, matched, e -> {
            String balance = e.details().get("Saldo");
            return balance == null ? null : List.of(e.identity(), balance);
        });
        match(old, incoming, matches, matched, Entry::identity);
        CsvImport.reconcile(old, incoming, matches, matched, confirm);

        List<Entry> merged = new ArrayList<>();
        if (matched.isEmpty()) {
            boolean prepend = precedesArchive(old, incoming);
            merged.addAll(prepend ? incoming : old);
            merged.addAll(prepend ? old : incoming);
        } else {
            // Keep archive-only rows in their gaps. Fill each shared position from the
            // new bank sequence, including any newly reported rows before that position.
            int next = 0;
            int sharedLeft = matched.size();
            for (Entry entry : old) {
                if (!matched.contains(entry.id())) {
                    merged.add(entry);
                    continue;
                }
                while (matches[next] == null) merged.add(incoming.get(next++));
                merged.add(matches[next++]);
                if (--sharedLeft == 0) merged.addAll(incoming.subList(next, incoming.size()));
            }
        }
        if (direction != 0) sortDays(merged, direction);
        return merged;
    }

    static void sortDays(List<Entry> entries, int direction) {
        Comparator<LocalDate> dates = direction > 0 ? Comparator.naturalOrder() : Comparator.reverseOrder();
        entries.sort(Comparator.comparing(e -> e.status() == Status.BOOKED ? e.booking() : null,
                Comparator.nullsLast(dates)));
    }

    private static void match(List<Entry> old, List<Entry> incoming, Entry[] matches,
                              Set<UUID> matched, Function<Entry,Object> key) {
        Map<Object,Deque<Entry>> available = new HashMap<>();
        for (Entry entry : old) {
            if (entry.status() != Status.BOOKED || matched.contains(entry.id()) || CsvImport.pendingMatch(entry)) continue;
            Object value = key.apply(entry);
            if (value != null) available.computeIfAbsent(value, ignored -> new ArrayDeque<>()).add(entry);
        }
        for (int i = 0; i < incoming.size(); i++) {
            if (matches[i] != null || incoming.get(i).status() != Status.BOOKED) continue;
            var candidates = available.get(key.apply(incoming.get(i)));
            if (candidates == null || candidates.isEmpty()) continue;
            matches[i] = candidates.removeFirst();
            matched.add(matches[i].id());
        }
    }

    // Disjoint responses have no common position. Place clearly separate date ranges
    // in the bank's observed direction, otherwise keep the blocks in arrival order.
    private static boolean precedesArchive(List<Entry> old, List<Entry> incoming) {
        int direction = dateDirection(incoming);
        if (direction == 0) direction = dateDirection(old);
        if (direction == 0 || old.isEmpty() || incoming.isEmpty()) return false;
        Comparator<LocalDate> order = direction > 0 ? Comparator.naturalOrder() : Comparator.reverseOrder();
        var lastIncoming = incoming.stream().map(Entry::booking).filter(Objects::nonNull).max(order);
        var firstOld = old.stream().map(Entry::booking).filter(Objects::nonNull).min(order);
        return lastIncoming.isPresent() && firstOld.isPresent() && order.compare(lastIncoming.get(), firstOld.get()) < 0;
    }

    static int dateDirection(List<Entry> entries) {
        LocalDate first = null, last = null;
        for (Entry entry : entries) {
            if (entry.status() != Status.BOOKED || entry.booking() == null) continue;
            if (first == null) first = entry.booking();
            last = entry.booking();
        }
        return first == null ? 0 : last.compareTo(first);
    }

    static List<Movement> history(List<Entry> entries, List<Transfer> transfers) {
        return interleaveTransfers(entries, transfers, dateDirection(entries) > 0);
    }

    static List<Movement> display(Ledger ledger) {
        var booked = ledger.entries().stream().filter(e -> e.status() == Status.BOOKED).toList();
        int direction = balanceDirection(booked);
        if (direction == 0) direction = dateDirection(booked);
        // If neither dates nor balances distinguish the direction, the last delivered row is first.
        var newestFirst = direction >= 0 ? booked.reversed() : booked;
        List<Movement> rows = new ArrayList<>();
        ledger.entries().stream().filter(e -> e.status() == Status.PENDING).forEachOrdered(rows::add);
        rows.addAll(interleaveTransfers(newestFirst, ledger.transfers(), false));
        return List.copyOf(rows);
    }

    // Adjacent running balances give an ordering even when a whole report has one booking date.
    static int balanceDirection(List<Entry> booked) {
        int forward = 0, backward = 0;
        BigDecimal previous = null;
        for (int i = 0; i < booked.size(); i++) {
            Entry entry = booked.get(i);
            BigDecimal balance = null;
            String value = entry.details().get("Saldo");
            if (value != null) {
                try { balance = new BigDecimal(value); }
                catch (NumberFormatException ignored) { /* Unstructured bank field. */ }
            }
            if (previous != null && balance != null) {
                Entry prior = booked.get(i - 1);
                String unit = entry.details().getOrDefault("Saldo Währung", entry.currency());
                if (unit.equals(entry.currency()) && unit.equals(prior.currency())
                        && unit.equals(prior.details().getOrDefault("Saldo Währung", prior.currency()))) {
                    if (balance.subtract(previous).compareTo(entry.amount()) == 0) forward++;
                    if (previous.subtract(balance).compareTo(prior.amount()) == 0) backward++;
                }
            }
            previous = balance;
        }
        return Integer.compare(forward, backward);
    }

    private static List<Movement> interleaveTransfers(List<Entry> entries, List<Transfer> transfers, boolean ascending) {
        if (transfers.isEmpty()) return List.copyOf(entries);
        Comparator<LocalDate> dates = ascending ? Comparator.naturalOrder() : Comparator.reverseOrder();
        var local = transfers.stream().sorted(Comparator.comparing(Transfer::booking, dates)).toList();
        List<Movement> result = new ArrayList<>(entries.size() + local.size());
        int next = 0;
        for (Entry entry : entries) {
            while (next < local.size() && (entry.booking() == null || dates.compare(local.get(next).booking(), entry.booking()) < 0))
                result.add(local.get(next++));
            result.add(entry);
        }
        result.addAll(local.subList(next, local.size()));
        return List.copyOf(result);
    }
}
