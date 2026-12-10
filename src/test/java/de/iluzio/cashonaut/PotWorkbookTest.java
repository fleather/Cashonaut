package de.iluzio.cashonaut;

import java.io.*;
import java.math.BigDecimal;
import java.nio.file.*;
import java.util.*;
import java.util.function.Consumer;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class PotWorkbookTest {
    @TempDir Path dir;
    final PotFixture sample = new PotFixture();

    private Archive state(Ledger ledger) {
        return new Archive(List.of(sample.login), List.of(ledger));
    }

    private static void row(Sheet sheet, int index, String... values) {
        Row row = sheet.createRow(index);
        for (int c = 0; c < values.length; c++) if (values[c] != null) row.createCell(c).setCellValue(values[c]);
    }

    // Built independently of the current writer using the original V1 column layout.
    private void writeV1(Path path, UUID booking) throws IOException {
        try (var book = new XSSFWorkbook(); var out = Files.newOutputStream(path)) {
            var meta = book.createSheet("Konfiguration");
            row(meta, 0, "Homebanking V1", "1", "1");
            row(meta, 1, "Zugang", sample.login.id().toString(), "Bank", "123", "test", "test", "true");
            row(meta, 2, "Konto", sample.empty.id().toString(), sample.login.id().toString(), "true", "Konto 2");
            var account = book.createSheet("Konto 2");
            row(account, 0, "key", "Giro", "DE1", "1", "1");
            row(account, 1, "Währung", "EUR");
            row(account, 2, "ID", "Status", "Buchungsdatum", "Wertstellung", "Betrag", "Währung", "Gegenpartei",
                    "Gegen-IBAN", "Verwendungszweck", "Buchungstext", "Abgleichreferenz", "Betrag exakt",
                    "Saldo", "Saldo Währung", "Saldostand", "Originaltext");
            row(account, 3, booking.toString(), "BOOKED", "2026-01-02", null, null, "EUR", "Händler", "DE2",
                    "Archiv", "Lastschrift", "NONREF", "-1.23", "234.56", "EUR", PotFixture.AS_OF.toString(), "=A1");
            account.getRow(3).createCell(4).setCellValue(-1.23);
            book.write(out);
        }
    }

    @Test void migrateRealV1LayoutOnlyOnSuccessfulSave() throws Exception {
        Path path = dir.resolve("alt.xlsx");
        UUID booking = UUID.randomUUID();
        writeV1(path, booking);
        byte[] before = Files.readAllBytes(path);
        var store = new WorkbookStore(path);
        Archive legacy = store.load();
        assertEquals("", legacy.logins().getFirst().tanMedium());
        Ledger old = legacy.ledgers().getFirst();
        assertEquals(Account.DEFAULT_TAB_COLOR, old.account().tabColor());
        assertTrue(old.pots().isEmpty());
        assertNull(old.balance());
        assertTrue(old.assignments().isEmpty());
        Entry entry = old.entries().getFirst();
        assertEquals(booking, entry.id());
        assertEquals(new BigDecimal("-1.23"), entry.amount());
        assertEquals("234.56", entry.details().get("Saldo"));
        assertEquals("=A1", entry.details().get("Originaltext"));
        assertArrayEquals(before, Files.readAllBytes(path));
        Login invalidLogin = new Login(sample.login.id(), "x".repeat(33000), "123", "test", "test", true);
        assertThrows(IllegalArgumentException.class, () -> store.save(legacy.configure(invalidLogin, List.of(), Set.of())));
        assertArrayEquals(before, Files.readAllBytes(path));
        Ledger updated = old.createPot("Ungebunden");
        updated = updated.assign(booking, updated.pots().getFirst().id());
        var changed = legacy.replace(updated);
        store.save(changed);
        assertEquals(changed, new WorkbookStore(path).load());
        assertEquals(entry, updated.entries().getFirst());
    }

    @Test void sharedTableRoundTripOrderExactDecimalsAndInactiveAccounts() throws Exception {
        Entry old = PotFixture.entry("1.23", "EUR", Status.BOOKED);
        Entry newer = new Entry(UUID.randomUUID(), Status.BOOKED, PotFixture.DATE.plusMonths(1), null,
                old.amount(), "EUR", "", "", "", "", "B", Map.of());
        Transfer future = new Transfer(UUID.randomUUID(), newer.booking(), Pot.FREE, sample.holiday,
                new BigDecimal("0.1234567890123456789"), "EUR", "Lokal");
        Transfer past = sample.transfer(sample.car, sample.holiday, "5");
        Ledger ledger = sample.pots.merge(PotFixture.fetch("5000", old, newer)).assign(old.id(), sample.holiday)
                .addTransfer(future).addTransfer(past).createPot("").createPot("Auto");
        Archive archive = state(ledger).configure(sample.login, List.of(ledger.account()), Set.of());
        assertFalse(archive.ledgers().getFirst().managed());
        var store = new WorkbookStore(dir.resolve("zeitreihe.xlsx"));
        store.load();
        store.save(archive);
        var read = store.load();
        assertEquals(archive, read);
        assertEquals(ledger, read.configure(sample.login, List.of(ledger.account()), Set.of("key")).ledgers().getFirst());
        try (var book = new XSSFWorkbook(Files.newInputStream(dir.resolve("zeitreihe.xlsx")))) {
            Sheet sheet = book.getSheetAt(1);
            int start = sheet.getLastRowNum() - 3;
            assertEquals(2, book.getNumberOfSheets());
            assertEquals("Homebanking V3", book.getSheetAt(0).getRow(0).getCell(0).getStringCellValue());
            assertEquals(List.of(past.id(), old.id(), newer.id(), future.id()), ledger.history().stream().map(Movement::id).toList());
            for (int i = 0; i < 4; i++)
                assertEquals(ledger.history().get(i).id().toString(), sheet.getRow(start+i).getCell(0).getStringCellValue());
            var transfer = sheet.getRow(start+3);
            assertEquals("INTERNAL_TRANSFER", transfer.getCell(12).getStringCellValue());
            assertEquals(CellType.NUMERIC, transfer.getCell(4).getCellType());
            assertNull(transfer.getCell(1));
            assertNull(transfer.getCell(7));
            assertEquals("BANK_TRANSACTION", sheet.getRow(start+1).getCell(12).getStringCellValue());
        }
    }

    @Test void potNamesRoundTripIncludingEmptyWhitespaceAndNamesLongerThanOneCell() throws Exception {
        String longName = "ä".repeat(32766) + "🚀" + "Z".repeat(32769);
        Ledger ledger = sample.pots.createPot(longName).createPot(" ").createPot("").createPot("=A1");
        var store = new WorkbookStore(dir.resolve("namen.xlsx"));
        store.load();
        store.save(state(ledger));
        assertEquals(state(ledger), store.load());
    }

    @Test void manualReactivationAndExternalConcurrentEditsAreCheckedOnReopen() throws Exception {
        Path path = dir.resolve("extern.xlsx");
        var store = new WorkbookStore(path);
        store.load();
        Ledger archived = sample.pots.archivePot(sample.holiday);
        store.save(state(archived));
        byte[] bytes = Files.readAllBytes(path);
        try (var book = new XSSFWorkbook(new ByteArrayInputStream(bytes)); var out = Files.newOutputStream(path)) {
            book.getSheetAt(1).getRow(4).getCell(2).setCellValue(false);
            book.write(out);
        }
        byte[] restored = Files.readAllBytes(path);
        assertThrows(IOException.class, () -> store.save(state(archived.renamePot(sample.car, "Lokal"))));
        assertArrayEquals(restored, Files.readAllBytes(path));
        assertEquals(state(sample.pots), store.load());
    }

    private void invalidCopy(byte[] valid, Consumer<Sheet> corrupt) throws Exception {
        Path path = dir.resolve("bearbeitet.xlsx");
        try (var book = new XSSFWorkbook(new ByteArrayInputStream(valid)); var out = Files.newOutputStream(path)) {
            corrupt.accept(book.getSheetAt(1));
            book.write(out);
        }
        byte[] before = Files.readAllBytes(path);
        var store = new WorkbookStore(path);
        IOException error = assertThrows(IOException.class, store::load);
        assertTrue(error.getMessage().contains("Kontoblatt"));
        assertThrows(IOException.class, () -> store.save(Archive.empty()));
        assertArrayEquals(before, Files.readAllBytes(path));
    }

    @Test void invalidReferencesArchivedBalanceCurrencyAndIdsProtectOriginal() throws Exception {
        Entry booking = PotFixture.entry("5", "EUR", Status.BOOKED);
        Ledger ledger = sample.pots.merge(PotFixture.fetch("3000", booking)).assign(booking.id(), sample.holiday)
                .addTransfer(sample.transfer(sample.car, sample.holiday, "5"));
        Path path = dir.resolve("original.xlsx");
        var store = new WorkbookStore(path);
        store.load(); store.save(state(ledger));
        var bytes = Files.readAllBytes(path);
        invalidCopy(bytes, s -> s.getRow(4).getCell(2).setCellValue("true"));
        invalidCopy(bytes, s -> s.getRow(5).getCell(0).setCellValue(sample.holiday.toString()));
        invalidCopy(bytes, s -> s.getRow(7).getCell(13).setCellValue(UUID.randomUUID().toString()));
        invalidCopy(bytes, s -> s.getRow(7).getCell(1).setCellValue("PENDING"));
        invalidCopy(bytes, s -> s.getRow(8).getCell(15).setCellValue(sample.car.toString()));
        invalidCopy(bytes, s -> s.getRow(8).getCell(14).setCellValue(UUID.randomUUID().toString()));
        invalidCopy(bytes, s -> s.getRow(8).getCell(5).setCellValue("USD"));
        invalidCopy(bytes, s -> s.getRow(8).getCell(0).setCellValue(booking.id().toString()));
        invalidCopy(bytes, s -> s.getRow(8).getCell(16).setCellValue("0"));
        invalidCopy(bytes, s -> s.getRow(8).createCell(1).setCellValue("BOOKED"));
        invalidCopy(bytes, s -> s.getRow(8).getCell(12).setCellValue("Anderes"));
    }
}
