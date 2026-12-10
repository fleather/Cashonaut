package de.iluzio.cashonaut;

import java.io.*;
import java.math.BigDecimal;
import java.nio.file.*;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import javax.swing.*;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.kapott.hbci.GV_Result.GVRKUms.UmsLine;
import org.kapott.hbci.structures.Value;
import static org.junit.jupiter.api.Assertions.*;

class HomebankingTest {
    @TempDir Path dir;
    final Login login = new Login(UUID.randomUUID(),"Hausbank","12345678","test","kunde",true);
    final Account a = new Account("a","Girokonto","DE1", Map.of("Name","Müller"));
    final Account b = new Account("b","Sparkonto","DE2", Map.of());
    @Test void queueFailureIncludesTheNestedFinTsValidationError() {
        org.kapott.hbci.manager.HBCIUtils.initThread(new Properties(),
                new org.kapott.hbci.callback.HBCICallbackConsole());
        try {
            String validation = "Property my.number wurde nicht gesetzt";
            var cause = new org.kapott.hbci.exceptions.InvalidUserDataException(validation);
            String queue = "Fehler beim Hinzufügen des Auftrages KUmsZeitCamt1 zum aktuellen Dialog";
            var failure = new IllegalStateException("Fetching turnovers failed: " + queue,
                    new org.kapott.hbci.exceptions.HBCI_Exception(queue, cause));
            assertEquals(failure.getMessage() + "\n" + validation, Refresh.message(failure));
            assertEquals(validation, Refresh.message(cause));
        } finally {
            org.kapott.hbci.manager.HBCIUtils.doneThread();
        }
    }

    @Test void showsNestedBankErrorsWithoutProtocolParametersOrDuplicates() {
        org.kapott.hbci.manager.HBCIUtils.initThread(new Properties(),
                new org.kapott.hbci.callback.HBCICallbackConsole());
        try {
            var status = new org.kapott.hbci.status.HBCIMsgStatus();
            var reply = new org.kapott.hbci.status.HBCIRetVal(null,null,null,"9955",
                    "Die Gerätebezeichnung ist unbekannt.",new String[]{"intern"});
            status.globStatus.addRetVal(reply);
            status.segStatus.addRetVal(reply);
            var failure = new IllegalStateException("Fetching accounts failed",
                    new org.kapott.hbci.exceptions.ProcessException("Dialog abgebrochen",status));
            assertEquals("Fetching accounts failed\n9955 – Die Gerätebezeichnung ist unbekannt.",
                    Refresh.message(failure));
        } finally {
            org.kapott.hbci.manager.HBCIUtils.doneThread();
        }
    }

    @Test void tanMediaSelectionReturnsOneExactBankName() {
        var callback = new TanMediaCallback(null, names -> {
            assertEquals(List.of("Telefon","Tablet Büro"), names);
            return names.getLast();
        });
        var buffer = new StringBuffer("Telefon|Tablet Büro");
        int reason = org.kapott.hbci.callback.HBCICallback.NEED_PT_TANMEDIA;
        callback.callback(null,reason,"",0,buffer);
        assertEquals("Tablet Büro",buffer.toString());
        callback.callback(null,reason,"",0,buffer);
        assertEquals("Tablet Büro",buffer.toString());
    }

    @Test void tanMediaWithoutListAllowsRegisteredNameOrCancellation() {
        var buffer = new StringBuffer();
        int reason = org.kapott.hbci.callback.HBCICallback.NEED_PT_TANMEDIA;
        new TanMediaCallback(null, names -> {
            assertTrue(names.isEmpty());
            return "Mein Gerät";
        }).callback(null,reason,"",0,buffer);
        assertEquals("Mein Gerät",buffer.toString());
        assertThrows(java.util.concurrent.CancellationException.class, () ->
                new TanMediaCallback(null,names -> null).callback(null,reason,"",0,new StringBuffer()));
    }

    @Test void configuredTanMediumAnswersWithoutPromptAfterReopening() throws Exception {
        var saved = new Login(login.id(), login.label(), login.bank(), login.user(), login.customer(),
                login.camt(), " Alle Geräte ");
        var store = new WorkbookStore(dir.resolve("tan-medium.xlsx"));
        store.load();
        store.save(initial().configure(saved, List.of(), Set.of()));
        var callback = new TanMediaCallback(null, store.load().logins().getFirst().tanMedium(),
                names -> fail("Unerwartete Rückfrage zum TAN-Medium"), result -> {});
        int reason = org.kapott.hbci.callback.HBCICallback.NEED_PT_TANMEDIA;
        for (String offered : List.of("", "Alle Geräte", "Telefon|Alle Geräte")) {
            var buffer = new StringBuffer(offered);
            callback.callback(null, reason, "", 0, buffer);
            assertEquals("Alle Geräte", buffer.toString());
        }
        assertThrows(IllegalArgumentException.class,
                () -> callback.callback(null, reason, "", 0, new StringBuffer("Telefon")));
    }

    Archive initial() { return Archive.empty().configure(login,List.of(a,b),Set.of("a","b")); }
    Entry booking(Status status, String ref, int day) {
        return new Entry(UUID.randomUUID(),status,LocalDate.of(2026,2,day),null,new BigDecimal("-17.40"),
                "EUR","Müller","DE2","Einkauf\nBrot","Lastschrift",ref,Map.of("Zeile","=A2","Leer",""));
    }
    @Test void identicalUnreferencedBookingsKeepMultiplicityAndHistoricIds() {
        Ledger ledger = initial().ledgers().getFirst();
        Entry old = booking(Status.BOOKED,"",1), first = booking(Status.BOOKED,"",2), second = booking(Status.BOOKED,"",2);
        ledger = ledger.merge(new Fetch(List.of(old,first),false));
        Fetch overlap = new Fetch(List.of(booking(Status.BOOKED,"",2),second),false);
        ledger = ledger.merge(overlap);
        assertEquals(List.of(old,first,second),ledger.entries());
        assertEquals(ledger,ledger.merge(overlap));
        assertEquals(ledger,ledger.merge(new Fetch(List.of(),false)));
    }
    @Test void differingMandatesPreserveDistinctBookingsAcrossFetches() {
        Entry first = booking(Status.BOOKED,"",2);
        Entry other = new Entry(UUID.randomUUID(),first.status(),first.booking(),first.valueDate(),
                first.amount(),first.currency(),first.party(),first.iban(),first.purpose(),first.text(),"",
                Map.of("Mandats-ID","Mandat 2"));
        Ledger ledger = initial().ledgers().getFirst().merge(new Fetch(List.of(first),false))
                .merge(new Fetch(List.of(other),false));
        assertEquals(List.of(first,other),ledger.entries());
    }

    @Test void realEasyFinBuilderResolvesBankFromBundledDirectoryOffline() {
        var bank = new Login(login.id(),"Test","10050000","test","test",true);
        try (var client = new EasyFinBank(bank,"test",challenge -> "", methods -> "", media -> "")) {
            assertNotNull(client);
        }
    }

    @Test void multipleLoginsCanManageSameAccountKeyIndependently() throws Exception {
        var other = new Login(UUID.randomUUID(),"Zweite Bank","87654321","test","kunde",false);
        Archive state = initial().configure(other,List.of(a),Set.of("a"));
        var store = new WorkbookStore(dir.resolve("mehrere.xlsx"));
        store.load();
        store.save(state);
        assertEquals(state,store.load());
        assertEquals(2,state.logins().size());
        assertEquals(3,state.ledgers().size());
    }

    @Test void savedAccountNameSurvivesReopeningAndTurnoverRefresh() throws Exception {
        var file = dir.resolve("kontonamen.xlsx");
        var store = new WorkbookStore(file);
        store.load();
        var original = initial();
        var renamed = original.ledgers().getFirst().editSettings("Urlaub", "#2255aa", true);
        store.save(original.replace(renamed));
        var reopened = new WorkbookStore(file).load();
        assertEquals(renamed, reopened.ledgers().getFirst());
        var newBankName = new Account(b.key(), "Tagesgeld", b.iban(), Map.of());
        Bank bank = new Bank() {
            public List<Account> accounts() { return List.of(a, newBankName); }
            public Fetch fetch(Account account) { return new Fetch(List.of(booking(Status.BOOKED, "A", 2)), false); }
            public void close() {}
        };
        var ids = Set.of(renamed.id(), reopened.ledgers().getLast().id());
        var result = Refresh.run(reopened, ids, (l,p,t,m) -> bank, l -> "", t -> "", m -> "", progress -> {});
        assertEquals(2, result.completed());
        assertTrue(result.errors().isEmpty());
        assertEquals("Urlaub", result.archive().ledgers().getFirst().account().label());
        assertEquals("#2255AA", result.archive().ledgers().getFirst().account().tabColor());
        assertEquals(newBankName, result.archive().ledgers().getLast().account());
    }

    @Test void separateBankReferencesRemainSeparate() {
        Entry first = booking(Status.BOOKED,"A",2), second = booking(Status.BOOKED,"B",2);
        Ledger ledger = initial().ledgers().getFirst().merge(new Fetch(List.of(first,second),false));
        assertEquals(ledger,ledger.merge(new Fetch(List.of(booking(Status.BOOKED,"B",2)),false)));
        assertEquals(2,ledger.entries().size());
    }
    @Test void onlyCompletePendingSnapshotReplacesPending() {
        Entry booked = booking(Status.BOOKED,"A",2), pending = booking(Status.PENDING,"A",2);
        Ledger ledger = initial().ledgers().getFirst().merge(new Fetch(List.of(booked,pending),true));
        assertEquals(List.of(booked,pending),ledger.entries());
        assertEquals(ledger,ledger.merge(new Fetch(List.of(booking(Status.PENDING,"B",3)),false)));
        Entry replacement = booking(Status.PENDING,"B",3);
        assertEquals(List.of(booked,replacement),ledger.merge(new Fetch(List.of(replacement),true)).entries());
        assertEquals(List.of(booked),ledger.merge(new Fetch(List.of(),true)).entries());
    }
    @Test void deselectionAndRediscoveryKeepHistory() {
        Archive state = initial();
        Ledger ledger = state.ledgers().getFirst().merge(new Fetch(List.of(booking(Status.BOOKED,"A",2)),false));
        state = state.replace(ledger).configure(login,List.of(a),Set.of());
        assertFalse(state.ledgers().getFirst().managed());
        assertTrue(state.ledgers().getLast().managed());
        assertEquals(ledger,state.configure(login,List.of(a),Set.of("a")).ledgers().getFirst());
    }
    @Test void workbookReopensOfflineWithNumericAmountAndTechnicalFields() throws Exception {
        Path file = dir.resolve("bank.xlsx");
        WorkbookStore store = new WorkbookStore(file);
        assertEquals(Archive.empty(),store.load());
        Archive state = initial();
        state = state.replace(state.ledgers().getFirst().merge(new Fetch(List.of(booking(Status.PENDING,"",7)),true)));
        store.save(state);
        assertEquals(state,new WorkbookStore(file).load());
        try (var book = new XSSFWorkbook(file.toFile())) {
            assertEquals(3,book.getNumberOfSheets());
            var sheet = book.getSheetAt(1);
            var cell = sheet.getRow(sheet.getLastRowNum()).getCell(4);
            assertEquals(CellType.NUMERIC,cell.getCellType());
            assertEquals(-17.4,cell.getNumericCellValue());
        }
    }
    @Test void staleWriterCannotOverwriteNewerArchive() throws Exception {
        Path file = dir.resolve("bank.xlsx");
        var first = new WorkbookStore(file);
        var second = new WorkbookStore(file);
        first.load(); second.load();
        first.save(initial());
        byte[] before = Files.readAllBytes(file);
        assertThrows(IOException.class,() -> second.save(Archive.empty()));
        assertArrayEquals(before,Files.readAllBytes(file));
    }

    @Test void singleAndCombinedRefreshBackUpTheWholeWorkbookBeforePin() throws Exception {
        Path file = dir.resolve("Mein Archiv.xlsx");
        var store = new WorkbookStore(file);
        store.load();
        Archive state = initial();
        store.save(state);
        Set<UUID> all = Set.of(state.ledgers().getFirst().id(), state.ledgers().getLast().id());
        Set<UUID> single = Set.of(state.ledgers().getLast().id());
        Map<Path, byte[]> backups = new HashMap<>();
        Bank bank = new Bank() {
            public List<Account> accounts() { return List.of(a, b); }
            public Fetch fetch(Account account) {
                return new Fetch(List.of(booking(Status.BOOKED, UUID.randomUUID().toString(), 2)), false);
            }
            public void close() {}
        };
        for (var selection : List.of(all, single)) {
            byte[] before = Files.readAllBytes(file);
            var result = Refresh.runAndSave(store, state, selection, (l,p,t,m) -> bank, l -> {
                assertDoesNotThrow(() -> {
                    try (var files = Files.list(dir.resolve("backups"))) {
                        var created = files.filter(path -> !backups.containsKey(path)).toList();
                        assertEquals(1, created.size());
                        Path backup = created.getFirst();
                        assertTrue(backup.getFileName().toString().matches(
                                "\\d{4}-\\d{2}-\\d{2}_\\d{2}-\\d{2}-\\d{2}-\\d{3}(-\\d+)?_Mein Archiv\\.xlsx"));
                        assertArrayEquals(before, Files.readAllBytes(backup));
                        backups.put(backup, before);
                    }
                    assertArrayEquals(before, Files.readAllBytes(file));
                });
                return "Test";
            }, t -> "", m -> "", progress -> {});
            assertEquals(selection.size(), result.completed());
            state = result.archive();
            assertEquals(state, new WorkbookStore(file).load());
        }
        assertEquals(2, backups.size());
        for (var backup : backups.entrySet())
            assertArrayEquals(backup.getValue(), Files.readAllBytes(backup.getKey()));
    }

    @Test void backupFailureStopsRefreshBeforePinOrBankAccess() throws Exception {
        Path file = dir.resolve("bank.xlsx");
        var store = new WorkbookStore(file);
        store.load();
        Archive state = initial();
        store.save(state);
        byte[] before = Files.readAllBytes(file);
        Files.createFile(dir.resolve("backups"));
        var ids = Set.of(state.ledgers().getFirst().id());
        assertThrows(IOException.class, () -> Refresh.runAndSave(store, state, ids,
                (l,p,t,m) -> fail("Bankverbindung vor Sicherung"), l -> fail("PIN vor Sicherung"),
                t -> "", m -> "", progress -> {}));
        assertArrayEquals(before, Files.readAllBytes(file));
    }

    @Test void backupCopiesCurrentDiskBytesEvenAfterExternalChanges() throws Exception {
        Path file = dir.resolve("bank.xlsx");
        var store = new WorkbookStore(file);
        store.load();
        store.save(initial());
        var other = new WorkbookStore(file);
        other.load();
        other.save(Archive.empty());
        byte[] current = Files.readAllBytes(file);
        store.backupBeforeRefresh();
        try (var files = Files.list(dir.resolve("backups"))) {
            var copies = files.toList();
            assertEquals(1, copies.size());
            assertArrayEquals(current, Files.readAllBytes(copies.getFirst()));
        }
        assertThrows(IOException.class, () -> store.save(initial()));
        assertArrayEquals(current, Files.readAllBytes(file));
    }
    @Test void corruptFileCannotBeOverwritten() throws Exception {
        Path file = dir.resolve("bank.xlsx");
        Files.writeString(file,"defekt");
        var store = new WorkbookStore(file);
        assertThrows(IOException.class,store::load);
        assertThrows(IOException.class,() -> store.save(initial()));
        assertEquals("defekt",Files.readString(file));
    }
    @Test void failedSerializationPreservesCommittedFile() throws Exception {
        Path file = dir.resolve("bank.xlsx");
        var store = new WorkbookStore(file);
        store.load(); store.save(initial());
        byte[] before = Files.readAllBytes(file);
        var bad = new Login(login.id(),"x".repeat(33000),"bank","user","customer",false);
        assertThrows(IllegalArgumentException.class,() -> store.save(initial().configure(bad,List.of(),Set.of())));
        assertArrayEquals(before,Files.readAllBytes(file));
        assertEquals(initial().logins(),new WorkbookStore(file).load().logins());
    }
    @Test void failedAccountPreservesArchiveAndOtherAccountSucceeds() {
        Archive initial = initial();
        Ledger saved = initial.ledgers().getLast().merge(new Fetch(List.of(booking(Status.PENDING,"P",1)),true));
        Archive start = initial.replace(saved);
        var pins = new AtomicInteger();
        var closed = new AtomicInteger();
        Bank fake = new Bank() {
            public List<Account> accounts() { return List.of(a,b); }
            public Fetch fetch(Account account) {
                if (account.equals(b)) throw new IllegalStateException("Teilantwort");
                return new Fetch(List.of(booking(Status.BOOKED,"A",2)),false);
            }
            public void close() { closed.incrementAndGet(); }
        };
        var ids = Set.of(saved.id(),start.ledgers().getFirst().id());
        var result = Refresh.run(start,ids,(l,p,t,m) -> fake,l -> { pins.incrementAndGet(); return "Test"; },
                t -> "", m -> "", progress -> {});
        assertEquals(1,result.completed());
        assertEquals(1,result.errors().size());
        assertEquals(1,pins.get());
        assertEquals(1,closed.get());
        assertEquals(saved,result.archive().ledgers().getLast());
        var single = Refresh.run(result.archive(),Set.of(start.ledgers().getFirst().id()),(l,p,t,m) -> fake,
                l -> { pins.incrementAndGet(); return "Test"; },t -> "",m -> "", progress -> {});
        assertEquals(2,pins.get());
        assertEquals(result.archive(),single.archive());
        assertTrue(single.errors().isEmpty());
    }
    @Test void mapsActualEasyFinTypesAndPlaceholderReferences() {
        UmsLine line = new UmsLine();
        line.value = new Value("-12.30","EUR");
        line.usage = List.of("A","B");
        line.instref = "NONREF";
        line.endToEndId = "EREF";
        Entry entry = EasyFinBank.convert(line);
        assertEquals("",entry.reference());
        assertEquals("A\nB",entry.purpose());
        assertEquals("B",entry.details().get("Verwendungszweck 2"));
        assertEquals("EREF",entry.details().get("End-to-End-ID"));
        assertEquals(Status.BOOKED,entry.status());
    }
    @Test void offlineAccountPanelBuildsOnSwingThread() throws Exception {
        Ledger ledger = initial().ledgers().getFirst().merge(new Fetch(List.of(booking(Status.BOOKED,"A",2)),false));
        SwingUtilities.invokeAndWait(() -> {
            var calls = new AtomicInteger();
            var panel = new LedgerPanel(ledger,calls::incrementAndGet);
            panel.fetch.doClick();
            assertEquals(1,calls.get());
        });
    }
}
