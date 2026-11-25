package de.homebanking;

import java.io.*;
import java.math.BigDecimal;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.security.*;
import java.time.LocalDate;
import java.util.*;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

final class WorkbookStore {
    private static final String META = "Konfiguration";
    private static final String FORMAT = "Homebanking V1";
    private static final List<String> HEAD = List.of("ID", "Status", "Buchungsdatum", "Wertstellung",
            "Betrag", "Währung", "Gegenpartei", "Gegen-IBAN", "Verwendungszweck", "Buchungstext",
            "Abgleichreferenz", "Betrag exakt");
    private final Path path;
    private byte[] revision;
    private boolean loaded;

    WorkbookStore(Path path) { this.path = path.toAbsolutePath().normalize(); }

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
                throw new IOException("Ungültiges Homebanking-Archiv: " + path, e);
            }
        }
        revision = hash;
        loaded = true;
        return result;
    }

    void save(Archive archive) throws IOException {
        if (!loaded) throw new IOException("Archiv zuerst erfolgreich öffnen.");
        Files.createDirectories(path.getParent());
        Path temp = Files.createTempFile(path.getParent(), ".homebanking-", ".xlsx");
        try {
            MessageDigest hash = digest();
            try (XSSFWorkbook book = new XSSFWorkbook();
                 var output = new DigestOutputStream(Files.newOutputStream(temp), hash)) {
                write(book, archive);
                book.write(output);
            }
            try (var out = FileChannel.open(temp, StandardOpenOption.WRITE)) { out.force(true); }
            // A stable lock file also serializes two processes during first creation.
            try (var channel = FileChannel.open(path.resolveSibling("." + path.getFileName() + ".lock"),
                    StandardOpenOption.CREATE, StandardOpenOption.WRITE); var lock = channel.lock()) {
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
            row(meta, n++, "Zugang", l.id(), l.label(), l.bank(), l.user(), l.customer(), l.camt());
        for (Ledger l : archive.ledgers()) {
            String sheetName = "Konto " + n;
            row(meta, n++, "Konto", l.id(), l.login(), l.managed(), sheetName);
            Sheet sheet = book.createSheet(sheetName);
            Account a = l.account();
            row(sheet, 0, a.key(), a.label(), a.iban(), a.details().size(), l.entries().size());
            int r = 1;
            for (var field : new TreeMap<>(a.details()).entrySet())
                row(sheet, r++, field.getKey(), field.getValue());
            SortedSet<String> details = new TreeSet<>();
            l.entries().forEach(e -> details.addAll(e.details().keySet()));
            List<String> headers = new ArrayList<>(HEAD);
            headers.addAll(details);
            row(sheet, r++, headers.toArray());
            for (Entry e : l.entries()) {
                Row data = row(sheet, r++, e.id(), e.status(), e.booking(), e.valueDate(), null, e.currency(),
                        e.party(), e.iban(), e.purpose(), e.text(), e.reference(), e.amount().toPlainString());
                data.createCell(4).setCellValue(e.amount().doubleValue());
                int c = HEAD.size();
                for (String field : details) {
                    if (e.details().containsKey(field)) data.createCell(c).setCellValue(e.details().get(field));
                    c++;
                }
            }
        }
    }

    private static Archive read(XSSFWorkbook book) {
        Sheet meta = Objects.requireNonNull(book.getSheet(META));
        Row info = meta.getRow(0);
        require(FORMAT.equals(s(info,0)));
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
            logins.add(new Login(id,s(r,2),s(r,3),s(r,4),s(r,5),bool(r,6)));
        }
        for (int i = 1; i <= accounts; i++) {
            Row r = meta.getRow(banks+i);
            UUID id = uuid(r,1), login = uuid(r,2);
            String name = s(r,4);
            require(s(r,0).equals("Konto") && ledgerIds.add(id) && loginIds.contains(login) && sheetNames.add(name));
            Sheet sheet = book.getSheet(name);
            Row a = sheet.getRow(0);
            int fields = count(a,3), entries = count(a,4);
            require(sheet.getLastRowNum() == (long)fields + 1 + entries);
            Map<String,String> metadata = new TreeMap<>();
            for (int j = 1; j <= fields; j++) {
                Row field = sheet.getRow(j);
                require(metadata.put(s(field,0),s(field,1)) == null);
            }
            Account account = new Account(s(a,0),s(a,1),s(a,2),metadata);
            require(accountKeys.add(List.of(login.toString(),account.key())));
            Row head = sheet.getRow(fields+1);
            for (int c = 0; c < HEAD.size(); c++) require(HEAD.get(c).equals(s(head,c)));
            List<Entry> transactions = new ArrayList<>();
            Set<UUID> ids = new HashSet<>();
            for (int j = 0; j < entries; j++) {
                Row t = sheet.getRow(fields+2+j);
                Map<String,String> extra = new HashMap<>();
                for (int c = HEAD.size(); c < head.getLastCellNum(); c++)
                    if (t.getCell(c) != null) require(extra.put(s(head,c),s(t,c)) == null);
                UUID entryId = uuid(t,0);
                BigDecimal amount = new BigDecimal(s(t,11));
                require(ids.add(entryId) && t.getCell(4).getNumericCellValue() == amount.doubleValue());
                transactions.add(new Entry(entryId,Status.valueOf(s(t,1)),date(t,2),date(t,3),amount,
                        s(t,5),s(t,6),s(t,7),s(t,8),s(t,9),s(t,10),extra));
            }
            ledgers.add(new Ledger(id,login,account,bool(r,3),transactions));
        }
        return new Archive(logins, ledgers);
    }

    private static Row row(Sheet sheet, int index, Object... values) {
        Row r = sheet.createRow(index);
        for (int i = 0; i < values.length; i++)
            if (values[i] != null) r.createCell(i).setCellValue(values[i].toString());
        return r;
    }
    private static String s(Row r, int c) { return r.getCell(c).getStringCellValue(); }
    private static UUID uuid(Row r,int c) { return UUID.fromString(s(r,c)); }
    private static LocalDate date(Row r,int c) { return r.getCell(c) == null ? null : LocalDate.parse(s(r,c)); }
    private static int count(Row r,int c) {
        int n = Integer.parseInt(s(r,c));
        require(n >= 0);
        return n;
    }
    private static boolean bool(Row r,int c) {
        String value = s(r,c);
        require(Set.of("true","false").contains(value));
        return Boolean.parseBoolean(value);
    }
    private static void require(boolean valid) {
        if (!valid) throw new IllegalArgumentException("Inkonsistente Archivstruktur");
    }
}
