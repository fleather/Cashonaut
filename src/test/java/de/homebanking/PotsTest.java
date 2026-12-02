package de.homebanking;

import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PotsTest extends PotFixture {
    @Test void specificationExampleAndNegativeRemainder() {
        Ledger initial = pots.merge(fetch("1000"));
        Ledger distributed = initial.addTransfer(transfer(Pot.FREE, holiday, "500"))
                .addTransfer(transfer(Pot.FREE, car, "500"));
        amount("0", distributed, Pot.FREE);
        Entry expense = entry("-700", "EUR", Status.BOOKED);
        Ledger spent = distributed.merge(fetch("300", expense)).assign(expense.id(), holiday);
        amount("-200", spent, holiday);
        amount("500", spent, car);
        amount("0", spent, Pot.FREE);
        assertEquals(expense, spent.entries().getFirst());
        amount("-700", spent.assign(expense.id(), Pot.FREE), Pot.FREE);
        amount("-200", spent.assign(expense.id(), car), car);
    }

    @Test void incompleteHistoryUnknownBalanceAndCurrency() {
        Ledger shifted = pots.addTransfer(transfer(Pot.FREE, holiday, "2000"));
        assertNull(shifted.balances().get(Pot.FREE));
        Ledger known = shifted.merge(fetch("5000"));
        amount("3000", known, Pot.FREE);
        amount("3000", known.merge(new Fetch(List.of(), false)), Pot.FREE);
        assertEquals(known, known.merge(new Fetch(List.of(), false,
                new BookedBalance(BigDecimal.ONE, "EUR", AS_OF.minusSeconds(1)))));
        Entry usd = entry("9", "USD", Status.BOOKED);
        Ledger foreign = known.merge(new Fetch(List.of(usd), false));
        assertThrows(IllegalArgumentException.class, () -> foreign.assign(usd.id(), holiday));
        assertThrows(IllegalArgumentException.class, () -> shifted.addTransfer(transfer(car, UUID.randomUUID(), "1")));
        assertThrows(IllegalArgumentException.class, () -> transfer(car, car, "1"));
        assertThrows(IllegalArgumentException.class, () -> transfer(car, holiday, "0"));
    }

    @Test void pendingAndOverlappingRefreshPreserveLocalRecords() {
        Entry pending = entry("20.41", "EUR", Status.PENDING);
        Transfer shift = transfer(holiday, car, "10.10");
        Ledger before = pots.merge(new Fetch(List.of(pending), true)).addTransfer(shift);
        assertThrows(IllegalArgumentException.class, () -> before.assign(pending.id(), car));
        Entry booked = entry("20.41", "EUR", Status.BOOKED);
        Ledger assigned = before.merge(new Fetch(List.of(booked), true)).assign(booked.id(), holiday);
        amount("10.31", assigned, holiday);
        assertEquals(assigned, assigned.merge(new Fetch(List.of(entry("20.41", "EUR", Status.BOOKED)), true)));
        Transfer edited = new Transfer(shift.id(), DATE.minusYears(2), car, Pot.FREE,
                new BigDecimal("2.50"), "EUR", "Rückweg");
        Ledger changed = assigned.editTransfer(edited);
        amount("-2.5", changed, car);
        amount("0", changed.deleteTransfer(edited.id()).assign(booked.id(), Pot.FREE), holiday);
    }

    @Test void failedAccountRefreshAndSubsequentOverlapPreserveLocalEdits() {
        Entry old = entry("25", "EUR", Status.BOOKED);
        Ledger edited = pots.merge(fetch("100", old)).assign(old.id(), holiday)
                .addTransfer(transfer(Pot.FREE, car, "0.12"));
        var initial = new Archive(List.of(login), List.of(edited));
        var fail = new java.util.concurrent.atomic.AtomicBoolean(true);
        var bank = new Bank() {
            public List<Account> accounts() { return List.of(account); }
            public Fetch fetch(Account current) {
                if (fail.get()) throw new IllegalStateException("Bankabruf unterbrochen");
                return new Fetch(List.of(entry("25", "EUR", Status.BOOKED)), false);
            }
            public void close() {}
        };
        var failed = Refresh.run(initial, Set.of(edited.id()), (l,p,t,m) -> bank,
                l -> "", t -> "", m -> "", msg -> {});
        assertEquals(0, failed.completed());
        assertEquals(1, failed.errors().size());
        assertEquals(initial, failed.archive());
        fail.set(false);
        var success = Refresh.run(failed.archive(), Set.of(edited.id()), (l,p,t,m) -> bank,
                l -> "", t -> "", m -> "", msg -> {});
        assertEquals(1, success.completed());
        assertEquals(initial, success.archive());
        assertEquals("EUR", edited.configure(new Account("key", "Giro", "DE1", Map.of()), true).currency());
    }

    @Test void archivalLocksBothEndsAndAssignmentsEvenWhenNamesAreReused() {
        Entry income = entry("20", "EUR", Status.BOOKED);
        Ledger assigned = pots.merge(fetch("100", income)).assign(income.id(), holiday);
        assertThrows(IllegalArgumentException.class, () -> assigned.archivePot(holiday));
        Transfer shift = transfer(holiday, car, "20");
        Ledger archived = assigned.addTransfer(shift).archivePot(holiday).createPot("Urlaub")
                .createPot("Ungebunden").createPot("Urlaub").createPot("");
        assertTrue(archived.pot(holiday).archived());
        assertEquals(holiday, archived.assignments().get(income.id()));
        assertThrows(IllegalArgumentException.class, () -> archived.assign(income.id(), car));
        assertThrows(IllegalArgumentException.class, () -> archived.renamePot(holiday, "Alt"));
        assertThrows(IllegalArgumentException.class, () -> archived.addTransfer(transfer(car, holiday, "9")));
        assertThrows(IllegalArgumentException.class, () -> archived.deleteTransfer(shift.id()));
        assertThrows(IllegalArgumentException.class, () -> archived.editTransfer(
                new Transfer(shift.id(), DATE, car, Pot.FREE, BigDecimal.TEN, "EUR", "")));
        assertNotEquals(holiday, archived.pots().get(2).id());
        assertEquals("Urlaub", archived.renamePot(car, "Urlaub").pot(car).name());
        assertThrows(IllegalArgumentException.class, () -> archived.archivePot(Pot.FREE));
    }
}
