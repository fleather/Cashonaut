package de.iluzio.cashonaut;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.*;
import javax.swing.RowFilter;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class BookingOrderTest extends PotFixture {
    private Entry debit(int day, String reference, String balance) {
        return new Entry(UUID.randomUUID(), Status.BOOKED, DATE.plusDays(day), null, new BigDecimal("-5"),
                "EUR", "Händler", "", "", "", reference, Map.of("Saldo", balance));
    }

    @Test void overlapRepairsBankOrderAndPreservesBalancesReceiptsAndAssignments(@TempDir Path dir) throws Exception {
        var historical = debit(-3, "alt", "100");
        var first = debit(0, "", "95").withReceipt("Bon.png");
        var third = debit(0, "", "85");
        var ledger = pots.merge(fetch("85", historical, third, first)).assign(first.id(), car);
        var missing = debit(-1, "nachgemeldet", "90");
        var latest = new Fetch(List.of(debit(0, "", "95"), missing, debit(0, "", "85")), false);
        var merged = ledger.merge(latest);
        var expected = List.of(historical, first, missing, third);
        assertEquals(expected, merged.entries());
        assertEquals(car, merged.assignments().get(first.id()));
        assertEquals(merged, merged.merge(latest));

        var file = dir.resolve("Bankreihenfolge.xlsx");
        var store = new WorkbookStore(file);
        store.load();
        store.save(new Archive(List.of(login), List.of(merged)));
        var reopened = store.load().ledgers().getFirst();
        assertEquals(expected, reopened.entries());
        assertEquals(expected.reversed(), new EntriesTable(reopened, new PotNames(reopened)).rows);
        try (var book = new XSSFWorkbook(file.toFile())) {
            var sheet = book.getSheetAt(1);
            int start = sheet.getLastRowNum() - expected.size() + 1;
            for (int i = 0; i < expected.size(); i++)
                assertEquals(expected.get(i).id().toString(), sheet.getRow(start + i).getCell(0).getStringCellValue());
        }
    }

    @Test void disjointRefreshRespectsBothBankDirectionsAndKeepsSameDayArrivalOrder() {
        var older = List.of(debit(0, "A", "100"), debit(1, "B", "95"));
        var newer = List.of(debit(2, "C", "90"), debit(3, "D", "85"));
        var ascending = empty.merge(new Fetch(newer, false)).merge(new Fetch(older, false));
        assertEquals(List.of(older.getFirst(), older.getLast(), newer.getFirst(), newer.getLast()), ascending.history());
        var descending = empty.merge(new Fetch(older.reversed(), false)).merge(new Fetch(newer.reversed(), false));
        assertEquals(ascending.history().reversed(), descending.history());
        var sameDay = debit(1, "X", "90");
        assertEquals(List.of(older.getLast(), sameDay), empty.merge(fetch("95", older.getLast()))
                .merge(fetch("90", sameDay)).history());
    }

    @Test void newestFirstAndPendingFirstAreIndependentOfTheStoredReportOrder(@TempDir Path dir) throws Exception {
        var first = debit(0, "A", "100");
        var last = debit(0, "B", "95");
        var pending = new Entry(UUID.randomUUID(), Status.PENDING, null, null, BigDecimal.TEN,
                "EUR", "", "", "", "", "P", Map.of());
        var asc = List.of(first, pending, last);
        var desc = List.of(last, first, pending);
        var secondAccount = new Account("two", "Zwei", "", Map.of());
        var accounts = Archive.empty().configure(login, List.of(account, secondAccount), Set.of(account.key(), secondAccount.key()));
        for (var ledger : accounts.ledgers())
            accounts = accounts.replace(ledger.merge(new Fetch(ledger.account().equals(account) ? asc : desc, true)));
        var store = new WorkbookStore(dir.resolve("Abfolge.xlsx"));
        store.load();
        store.save(accounts);
        for (var ledger : store.load().ledgers()) {
            boolean ascending = ledger.account().equals(account);
            assertEquals(ascending ? asc : desc, ledger.entries());
            var names = new PotNames(ledger);
            var model = new EntriesTable(ledger, names);
            assertEquals(List.of(pending, last, first), model.rows);

            var sorter = new BookingRowSorter();
            sorter.setModel(model);
            int amount = 0;
            while (!model.isField(amount, EntriesTable.Field.AMOUNT)) amount++;
            for (int click = 0; click < 2; click++) {
                sorter.toggleSortOrder(amount);
                assertEquals(pending, model.rows.get(sorter.convertRowIndexToModel(0)));
                for (int row = 0; row < sorter.getViewRowCount(); row++)
                    assertEquals(row, sorter.convertRowIndexToView(sorter.convertRowIndexToModel(row)));
            }
            sorter.setRowFilter(RowFilter.regexFilter("^-5$", amount));
            assertEquals(2, sorter.getViewRowCount());
            assertEquals(-1, sorter.convertRowIndexToView(0));
            sorter.setRowFilter(null);
            assertEquals(0, sorter.convertRowIndexToView(0));
        }
    }
}
