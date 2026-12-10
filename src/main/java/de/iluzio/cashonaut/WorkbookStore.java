package de.iluzio.cashonaut;

import java.io.*;
import java.math.BigDecimal;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.security.*;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import org.apache.poi.ss.SpreadsheetVersion;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

final class WorkbookStore {
    private static final DateTimeFormatter BACKUP_TIME = DateTimeFormatter.ofPattern("uuuu-MM-dd_HH-mm-ss-SSS");
    private static final String META = "Konfiguration";
    private static final String LEGACY = "Homebanking V1";
    private static final String POTS = "Homebanking V2", FORMAT = "Homebanking V3";
    private static final String BANK = "BANK_TRANSACTION", TRANSFER = "INTERNAL_TRANSFER";
    private static final List<String> POT_HEAD = List.of("Topf-ID", "Name", "Archiviert");
    private static final List<String> MOVEMENT_COLUMNS = List.of("Datensatztyp", "Topf-ID",
            "Quelltopf-ID", "Zieltopf-ID", "Archivposition");
    private static final List<String> HEAD = List.of("ID", "Status", "Buchungsdatum", "Wertstellung",
            "Betrag", "Währung", "Gegenpartei", "Gegen-IBAN", "Verwendungszweck", "Buchungstext",
            "Abgleichreferenz", "Betrag exakt");
    private final Path path;
    private byte[] revision;
    private boolean loaded;

    WorkbookStore(Path path) { this.path = path.toAbsolutePath().normalize(); }

    Path receiptDirectory() { return path.resolveSibling("belege"); }

    private FileChannel openLockChannel() throws IOException {
        return FileChannel.open(path.resolveSibling("." + path.getFileName() + ".lock"),
                StandardOpenOption.CREATE, StandardOpenOption.WRITE);
    }

    void backupBeforeRefresh() throws IOException {
        Path directory = path.resolveSibling("backups");
        try (var channel = openLockChannel(); var lock = channel.lock()) {
            Files.createDirectories(directory);
            Path temp = Files.createTempFile(directory, ".cashonaut-", ".part");
            try {
                try (var output = FileChannel.open(temp, StandardOpenOption.WRITE)) {
                    Files.copy(path, Channels.newOutputStream(output));
                    output.force(true);
                }
                if (Files.mismatch(path, temp) != -1)
                    throw new IOException("Die Kopie weicht von der aktuellen Archivdatei ab.");
                String timestamp = LocalDateTime.now().format(BACKUP_TIME);
                for (int copy = 1; ; copy++) {
                    String prefix = copy == 1 ? timestamp : timestamp + "-" + copy;
                    try {
                        Files.move(temp, directory.resolve(prefix + "_" + path.getFileName()));
                        break;
                    } catch (FileAlreadyExistsException e) {
                        // Keep both snapshots when two refreshes share a timestamp.
                    }
                }
            } finally { Files.deleteIfExists(temp); }
        } catch (IOException e) {
            throw new IOException("Abruf abgebrochen: Das Archiv " + path + " konnte nicht in "
                    + directory + " gesichert werden. " + e.getMessage(), e);
        }
    }

    Archive load() throws IOException {
        loaded = false;
        Archive result = Archive.empty();
        byte[] hash = null;
        if (!Files.notExists(path)) {
            byte[] bytes = Files.readAllBytes(path);
            try (XSSFWorkbook book = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
                result = read(book);
                hash = digest().digest(bytes);
            } catch (RuntimeException e) {
                throw new IOException("Ungültiges Cashonaut-Archiv " + path + ": " + e.getMessage(), e);
            }
        }
        revision = hash;
        loaded = true;
        return result;
    }

    void save(Archive archive) throws IOException {
        if (!loaded) throw new IOException("Archiv zuerst erfolgreich öffnen.");
        Files.createDirectories(path.getParent());
        Path temp = Files.createTempFile(path.getParent(), ".cashonaut-", ".xlsx");
        try {
            MessageDigest hash = digest();
            try (XSSFWorkbook book = new XSSFWorkbook();
                 var output = new DigestOutputStream(Files.newOutputStream(temp), hash)) {
                write(book, archive);
                book.write(output);
            }
            try (var out = FileChannel.open(temp, StandardOpenOption.WRITE)) { out.force(true); }
            try (var input = Files.newInputStream(temp); var check = new XSSFWorkbook(input)) {
                if (!archive.equals(read(check))) throw new IOException("Kontrolldaten weichen vom Archiv ab.");
            }
            // A stable lock file also serializes two processes during first creation.
            try (var channel = openLockChannel(); var lock = channel.lock()) {
                byte[] current = Files.notExists(path) ? null : digest().digest(Files.readAllBytes(path));
                if (!Arrays.equals(revision, current))
                    throw new IOException("Archiv wurde extern geändert. Bitte die Anwendung neu starten.");
                try {
                    Files.move(temp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } catch (AtomicMoveNotSupportedException e) {
                    Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING);
                }
                revision = hash.digest();
            }
        } finally { Files.deleteIfExists(temp); }
    }

    private static MessageDigest digest() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException e) { throw new AssertionError(e); }
    }

    private static void write(XSSFWorkbook book, Archive archive) {
        Sheet meta = book.createSheet(META);
        row(meta, 0, FORMAT, archive.logins().size(), archive.ledgers().size());
        int n = 1;
        for (Login l : archive.logins())
            row(meta, n++, "Zugang", l.id(), l.label(), l.bank(), l.user(), l.customer(), l.camt(), l.tanMedium());
        for (Ledger l : archive.ledgers()) {
            String sheetName = "Konto " + n;
            row(meta, n++, "Konto", l.id(), l.login(), l.managed(), sheetName);
            Sheet sheet = book.createSheet(sheetName);
            writeLedger(sheet, l);
        }
    }

    private static void writeLedger(Sheet sheet, Ledger ledger) {
        Account account = ledger.account();
        var history = ledger.history();
        row(sheet, 0, account.key(), account.bankName(), account.iban(), account.details().size(),
                history.size(), ledger.pots().size(), account.customName().isEmpty() ? null : account.customName(), account.tabColor());
        int r = 1;
        for (var field : new TreeMap<>(account.details()).entrySet())
            row(sheet, r++, field.getKey(), field.getValue());
        BookedBalance balance = ledger.balance();
        Row snapshot = row(sheet, r++, "Gebuchter Kontostand");
        if (balance != null) {
            writeAmount(snapshot, 1, 2, balance.amount());
            snapshot.createCell(3).setCellValue(balance.currency());
            snapshot.createCell(4).setCellValue(balance.asOf().toString());
        }
        Row potHeader = row(sheet, r++, POT_HEAD.toArray());
        for (Pot pot : ledger.pots()) writePot(sheet, r++, potHeader, pot);

        SortedSet<String> extra = new TreeSet<>();
        ledger.entries().forEach(e -> extra.addAll(e.details().keySet()));
        List<String> headers = new ArrayList<>(HEAD);
        headers.addAll(MOVEMENT_COLUMNS);
        headers.add("Belegdatei");
        headers.addAll(extra);
        row(sheet, r++, headers.toArray());
        // Retain the bank and local sequences when interleaving transfers in the sheet.
        Map<UUID, Integer> positions = new HashMap<>();
        ledger.entries().forEach(e -> positions.put(e.id(), positions.size()));
        ledger.transfers().forEach(t -> positions.put(t.id(), positions.size()));
        for (Movement movement : history) {
            Row data;
            if (movement instanceof Entry e) {
                data = row(sheet, r++, e.id(), e.status(), e.booking(), e.valueDate(), null, e.currency(),
                        e.party(), e.iban(), e.purpose(), e.text(), e.reference(), null, BANK,
                        ledger.assignments().get(e.id()), null, null, positions.get(e.id()),
                        e.receipt().isEmpty() ? null : e.receipt());
                int c = HEAD.size() + MOVEMENT_COLUMNS.size() + 1;
                for (String field : extra) {
                    if (e.details().containsKey(field)) data.createCell(c).setCellValue(e.details().get(field));
                    c++;
                }
            } else {
                Transfer t = (Transfer) movement;
                data = row(sheet, r++, t.id(), null, t.booking(), null, null, t.currency(), null, null,
                        t.purpose(), null, null, null, TRANSFER, null, t.source(), t.target(), positions.get(t.id()));
            }
            writeAmount(data, 4, 11, movement.amount());
        }
    }

    private static void writePot(Sheet sheet, int index, Row header, Pot pot) {
        Row definition = row(sheet, index, pot.id(), "");
        definition.createCell(2).setCellValue(pot.archived());
        int offset = 0, column = 1;
        String name = pot.name();
        while (offset < name.length()) {
            int length = Math.min(name.length() - offset, SpreadsheetVersion.EXCEL2007.getMaxTextLength());
            if (offset + length < name.length() && Character.isHighSurrogate(name.charAt(offset + length - 1)))
                length--;
            if (column >= POT_HEAD.size() && header.getCell(column) == null)
                header.createCell(column).setCellValue("Name (Fortsetzung " + (column - 2) + ")");
            definition.getCell(column, Row.MissingCellPolicy.CREATE_NULL_AS_BLANK)
                    .setCellValue(name.substring(offset, offset + length));
            offset += length;
            column = column == 1 ? POT_HEAD.size() : column + 1;
        }
    }

    private static void writeAmount(Row row, int numeric, int exact, BigDecimal amount) {
        row.createCell(numeric).setCellValue(amount.doubleValue());
        row.createCell(exact).setCellValue(amount.toPlainString());
    }

    private static Archive read(XSSFWorkbook book) {
        Sheet meta = book.getSheet(META);
        Ledger.check(meta != null, "Das Tabellenblatt „Konfiguration“ fehlt.");
        Row info = meta.getRow(0);
        boolean legacy = LEGACY.equals(s(info,0));
        boolean receipts = FORMAT.equals(s(info,0));
        Ledger.check(legacy || POTS.equals(s(info,0)) || receipts, "Unbekannte Archivversion.");
        int banks = count(info,1), accounts = count(info,2);
        require(book.getNumberOfSheets() == accounts + 1 && meta.getLastRowNum() == banks + accounts);
        List<Login> logins = new ArrayList<>();
        List<Ledger> ledgers = new ArrayList<>();
        Set<UUID> loginIds = new HashSet<>(), ledgerIds = new HashSet<>();
        Set<String> sheetNames = new HashSet<>(Set.of(META));
        Set<List<String>> accountKeys = new HashSet<>();
        for (int i = 1; i <= banks; i++) {
            Row r = meta.getRow(i);
            UUID id = uuid(r,1);
            require(s(r,0).equals("Zugang") && loginIds.add(id));
            logins.add(new Login(id,s(r,2),s(r,3),s(r,4),s(r,5),bool(r,6),absent(r,7) ? "" : s(r,7)));
        }
        for (int i = 1; i <= accounts; i++) {
            Row r = meta.getRow(banks+i);
            UUID id = uuid(r,1), login = uuid(r,2);
            String name = s(r,4);
            require(s(r,0).equals("Konto") && ledgerIds.add(id) && loginIds.contains(login) && sheetNames.add(name));
            try {
                Ledger ledger = readLedger(book.getSheet(name), id, login, bool(r,3), legacy, receipts);
                require(accountKeys.add(List.of(login.toString(), ledger.account().key())));
                ledgers.add(ledger);
            } catch (RuntimeException e) {
                throw new IllegalArgumentException("Kontoblatt „" + name + "“: " + e.getMessage(), e);
            }
        }
        return new Archive(logins, ledgers);
    }

    private static Ledger readLedger(Sheet sheet, UUID id, UUID login, boolean managed, boolean legacy, boolean receipts) {
        Ledger.check(sheet != null, "Das zugehörige Tabellenblatt fehlt.");
        Row info = sheet.getRow(0);
        int fields = count(info, 3), movements = count(info, 4), pots = legacy ? 0 : count(info, 5);
        require(sheet.getLastRowNum() == (long) fields + movements + pots + (legacy ? 1 : 3));
        Map<String,String> metadata = new HashMap<>();
        int r = 1;
        for (int j = 0; j < fields; j++) {
            Row field = sheet.getRow(r++);
            require(metadata.put(s(field,0), s(field,1)) == null);
        }
        Account account = new Account(s(info,0), s(info,1), s(info,2), metadata, absent(info,6) ? "" : s(info,6),
                absent(info,7) ? Account.DEFAULT_TAB_COLOR : s(info,7));
        BookedBalance balance = null;
        List<Pot> definitions = new ArrayList<>();
        if (!legacy) {
            Row snapshot = sheet.getRow(r++);
            require("Gebuchter Kontostand".equals(s(snapshot,0)) && snapshot.getLastCellNum() <= 5);
            if (snapshot.getLastCellNum() > 1)
                balance = new BookedBalance(readAmount(snapshot,1,2), s(snapshot,3), Instant.parse(s(snapshot,4)));
            Row potHeader = sheet.getRow(r++);
            checkHeader(potHeader, 0, POT_HEAD);
            for (int c = POT_HEAD.size(); c < potHeader.getLastCellNum(); c++)
                require(("Name (Fortsetzung " + (c - 2) + ")").equals(s(potHeader,c)));
            for (int j = 0; j < pots; j++) {
                Row p = sheet.getRow(r++);
                require(p != null && p.getLastCellNum() <= potHeader.getLastCellNum());
                var name = new StringBuilder(absent(p,1) ? "" : s(p,1));
                for (int c = POT_HEAD.size(); c < p.getLastCellNum(); c++) name.append(s(p,c));
                definitions.add(new Pot(uuid(p,0), name.toString(), bool(p,2)));
            }
        }
        Row head = sheet.getRow(r++);
        checkHeader(head, 0, HEAD);
        int extra = HEAD.size();
        if (!legacy) {
            checkHeader(head, extra, MOVEMENT_COLUMNS);
            extra += MOVEMENT_COLUMNS.size();
        }
        int receiptColumn = extra;
        if (receipts) checkHeader(head, extra++, List.of("Belegdatei"));
        List<String> detailKeys = new ArrayList<>();
        for (int c = extra; c < head.getLastCellNum(); c++) detailKeys.add(s(head,c));
        require(new HashSet<>(detailKeys).size() == detailKeys.size());
        Row[] ordered = new Row[movements];
        for (int j = 0; j < movements; j++) {
            Row data = sheet.getRow(r++);
            require(data.getLastCellNum() <= head.getLastCellNum());
            int position = legacy ? j : count(data,16);
            require(position < movements && ordered[position] == null);
            ordered[position] = data;
        }
        List<Entry> entries = new ArrayList<>();
        Map<UUID, UUID> assignments = new HashMap<>();
        List<Transfer> transfers = new ArrayList<>();
        for (Row data : ordered) {
            UUID movement = uuid(data,0);
            BigDecimal amount = readAmount(data,4,11);
            String type = legacy ? BANK : s(data,12);
            if (BANK.equals(type)) {
                Map<String,String> details = new HashMap<>();
                for (int j = 0; j < detailKeys.size(); j++)
                    if (data.getCell(extra+j) != null) details.put(detailKeys.get(j), s(data,extra+j));
                if (!legacy) {
                    require(absent(data,14) && absent(data,15));
                    if (!absent(data,13)) assignments.put(movement, uuid(data,13));
                }
                entries.add(new Entry(movement, Status.valueOf(s(data,1)), date(data,2), date(data,3), amount,
                        s(data,5), s(data,6), s(data,7), s(data,8), s(data,9), s(data,10), details,
                        receipts && !absent(data,receiptColumn) ? s(data,receiptColumn) : ""));
            } else {
                Ledger.check(TRANSFER.equals(type), "Unbekannter Datensatztyp: " + type);
                if (receipts) require(absent(data,receiptColumn));
                for (int bankField : List.of(1,3,6,7,9,10,13)) require(absent(data,bankField));
                for (int c = extra; c < data.getLastCellNum(); c++) require(absent(data,c));
                transfers.add(new Transfer(movement, LocalDate.parse(s(data,2)), uuid(data,14), uuid(data,15),
                        amount, s(data,5), absent(data,8) ? "" : s(data,8)));
            }
        }
        return new Ledger(id, login, account, managed, entries, balance, definitions, assignments, transfers);
    }

    private static void checkHeader(Row header, int start, List<String> expected) {
        for (int i = 0; i < expected.size(); i++) require(expected.get(i).equals(s(header,start+i)));
    }

    private static BigDecimal readAmount(Row row, int numeric, int exact) {
        BigDecimal amount = new BigDecimal(s(row,exact));
        Cell cell = row.getCell(numeric);
        Ledger.check(cell != null && cell.getCellType() == CellType.NUMERIC
                        && cell.getNumericCellValue() == amount.doubleValue(),
                "Numerischer Betrag und exakter Betrag widersprechen sich in Zeile " + (row.getRowNum()+1) + ".");
        return amount;
    }

    private static boolean absent(Row row, int c) {
        return row.getCell(c, Row.MissingCellPolicy.RETURN_BLANK_AS_NULL) == null;
    }

    private static Row row(Sheet sheet, int index, Object... values) {
        Row r = sheet.createRow(index);
        for (int i = 0; i < values.length; i++)
            if (values[i] != null) r.createCell(i).setCellValue(values[i].toString());
        return r;
    }
    private static String s(Row r, int c) {
        Ledger.check(r != null, "Erwartete Tabellenzeile fehlt.");
        Cell cell = r.getCell(c);
        Ledger.check(cell != null && cell.getCellType() == CellType.STRING,
                "Textwert fehlt in Zeile " + (r.getRowNum()+1) + ", Spalte " + (c+1) + ".");
        return cell.getStringCellValue();
    }
    private static UUID uuid(Row r,int c) {
        String text = s(r,c);
        UUID id = UUID.fromString(text);
        require(id.toString().equalsIgnoreCase(text));
        return id;
    }
    private static LocalDate date(Row r,int c) { return r.getCell(c) == null ? null : LocalDate.parse(s(r,c)); }
    private static int count(Row r,int c) {
        int n = Integer.parseInt(s(r,c));
        require(n >= 0);
        return n;
    }
    private static boolean bool(Row r,int c) {
        Cell cell = r.getCell(c);
        if (cell != null && cell.getCellType() == CellType.BOOLEAN) return cell.getBooleanCellValue();
        String value = s(r,c);
        require(Set.of("true","false").contains(value));
        return Boolean.parseBoolean(value);
    }
    private static void require(boolean valid) {
        if (!valid) throw new IllegalArgumentException("Inkonsistente Archivstruktur");
    }
}
