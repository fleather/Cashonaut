package de.iluzio.cashonaut;

import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.assertEquals;

class PotFixture {
    static final Instant AS_OF = Instant.parse("2026-11-30T12:00:00Z");
    static final LocalDate DATE = LocalDate.of(2026, 11, 12);
    final Login login = new Login(UUID.randomUUID(), "Bank", "123", "test", "test", true);
    final Account account = new Account("key", "Giro", "DE1", Map.of("Währung", "EUR"));
    final Ledger empty = Archive.empty().configure(login, List.of(account), Set.of("key")).ledgers().getFirst();
    final Ledger pots = empty.createPot("Urlaub").createPot("Auto");
    final UUID holiday = pots.pots().getFirst().id(), car = pots.pots().getLast().id();

    static Entry entry(String amount, String currency, Status status) {
        return new Entry(UUID.randomUUID(), status, DATE, null, new BigDecimal(amount), currency,
                "Händler", "DE2", "Text", "SEPA", "Ref", Map.of("Bankfeld", "Original"));
    }
    static Fetch fetch(String balance, Entry... entries) {
        return new Fetch(List.of(entries), true, new BookedBalance(new BigDecimal(balance), "EUR", AS_OF));
    }
    Transfer transfer(UUID from, UUID to, String amount) {
        return new Transfer(UUID.randomUUID(), DATE.minusYears(1), from, to, new BigDecimal(amount), "EUR", "");
    }
    void amount(String expected, Ledger ledger, UUID pot) {
        assertEquals(0, new BigDecimal(expected).compareTo(ledger.balances().get(pot)));
    }

}
