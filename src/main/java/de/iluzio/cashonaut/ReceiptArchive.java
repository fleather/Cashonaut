package de.iluzio.cashonaut;

import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.*;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardOpenOption.*;

final class ReceiptArchive {
    record Item(ReceiptFile file, ReceiptData data, BookingRef booking) {}
    record Outcome(String message, Path copy, boolean archived, boolean needsAttention) {}
    record Result(Archive archive, Map<Path, Outcome> outcomes) {}
    private record Copy(Path path, String hash) {}
    @FunctionalInterface interface Save { void write(Archive archive) throws IOException; }

    private final Path directory;

    ReceiptArchive(Path directory) { this.directory = directory; }

    Path resolve(String name) throws IOException {
        Receipts.checkFilename(name);
        Path target = directory.resolve(name);
        if (!Files.isRegularFile(target, NOFOLLOW_LINKS)) throw new IOException("Belegdatei fehlt oder ist nicht lesbar: " + target);
        return target;
    }

    Map<String, Path> contents() throws IOException {
        Map<String, Path> hashes = new HashMap<>();
        if (Files.notExists(directory)) return hashes;
        try (var files = Files.newDirectoryStream(directory, ReceiptFile::supported)) {
            for (Path path : files) {
                if (!Files.isRegularFile(path, NOFOLLOW_LINKS)) continue;
                hashes.put(ReceiptFile.hash(path), path);
                String original = ReceiptCrop.sourceHash(path);
                if (original != null) hashes.put(original, path);
            }
        }
        return hashes;
    }

    Result importAll(Archive current, List<Item> items, Save save) throws IOException {
        if (items.isEmpty()) return new Result(current, Map.of());
        Set<BookingRef> selected = new HashSet<>();
        for (Item item : items) {
            if (item.booking() == null) continue;
            Ledger.check(selected.add(item.booking()), "Mehrere Belege beanspruchen dieselbe Bankbuchung.");
            Ledger.check(Receipts.matches(current, item.data()).stream().anyMatch(m -> m.ref().equals(item.booking())),
                    "Die gewählte Buchung steht nicht mehr zur Verfügung: " + item.file().source());
        }

        Files.createDirectories(directory);
        // Includes unlinked imports and holds across the spreadsheet commit and source cleanup.
        try (var channel = FileChannel.open(directory.resolve(".import.lock"), CREATE, WRITE, NOFOLLOW_LINKS);
             var lock = channel.tryLock()) {
            if (lock == null) throw new IOException("Ein anderer Belegimport läuft bereits.");
            return copyAndCommit(current, items, save);
        } catch (java.nio.channels.OverlappingFileLockException ex) {
            throw new IOException("Ein anderer Belegimport läuft bereits.", ex);
        }
    }

    private Result copyAndCommit(Archive current, List<Item> items, Save save) throws IOException {
        Map<String, Path> hashes = contents();
        var reserved = new HashSet<String>();
        for (Ledger ledger : current.ledgers())
            for (Entry entry : ledger.entries()) reserved.add(entry.receipt().toLowerCase(Locale.ROOT));

        Map<Path, Outcome> outcomes = new LinkedHashMap<>();
        Map<Item, Copy> copied = new LinkedHashMap<>();
        Archive next = current;
        for (Item item : items) {
            ReceiptFile file = item.file();
            try {
                Path duplicate = hashes.get(file.hash());
                if (duplicate != null) {
                    outcomes.put(file.source(), new Outcome("Duplikat von " + duplicate + " · Quelle bleibt erhalten.", null, false, true));
                    continue;
                }
                if (file.source().toRealPath().startsWith(directory.toRealPath()))
                    throw new IOException("Die Quelldatei liegt bereits im Belegarchiv.");
                String name = file.filename(item.data(), item.booking() == null);
                Copy copy = copyVerified(file, item.data().bounds(), name, reserved);
                Path target = copy.path();
                hashes.put(file.hash(), target);
                hashes.put(copy.hash(), target);
                reserved.add(target.getFileName().toString().toLowerCase(Locale.ROOT));
                if (item.booking() != null) {
                    BookingRef ref = item.booking();
                    Ledger ledger = next.ledgers().stream().filter(l -> l.id().equals(ref.ledgerId())).findFirst().orElseThrow();
                    next = next.replace(ledger.attachReceipt(ref.entryId(), target.getFileName().toString()));
                }
                copied.put(item, copy);
            } catch (IOException | RuntimeException e) {
                outcomes.put(file.source(), new Outcome("Import fehlgeschlagen · Quelle bleibt erhalten. " + e.getMessage(), null, false, true));
            }
        }

        String saveError = null;
        if (next != current) {
            try { save.write(next); }
            catch (IOException | RuntimeException ex) {
                saveError = ex.getMessage() == null ? "Schreibfehler" : ex.getMessage();
                next = current;
            }
        }
        for (var copy : copied.entrySet()) {
            Item item = copy.getKey();
            Path source = item.file().source(), target = copy.getValue().path();
            if (item.booking() != null && saveError != null) {
                outcomes.put(source, new Outcome("Kopie unter " + target + " · Verknüpfung fehlgeschlagen: "
                        + saveError + " · Quelle bleibt erhalten.", target, false, true));
                continue;
            }
            try {
                verify(copy.getValue().hash(), target);
            } catch (IOException | RuntimeException ex) {
                outcomes.put(source, new Outcome("Archivkopie prüfen: " + target + " · Quelle bleibt erhalten. "
                        + ex.getMessage(), null, false, true));
                continue;
            }
            try {
                verify(item.file().hash(), source);
                Files.delete(source);
                outcomes.put(source, new Outcome("Archiviert · " + target.getFileName(), target, true, false));
            } catch (IOException | RuntimeException ex) {
                outcomes.put(source, new Outcome("Archiviert unter " + target + " · Quelle konnte nicht gelöscht werden: "
                        + source + " · " + ex.getMessage(), target, true, true));
            }
        }
        return new Result(next, Map.copyOf(outcomes));
    }

    private Copy copyVerified(ReceiptFile file, ReceiptBounds bounds, String name, Set<String> reserved) throws IOException {
        Receipts.checkFilename(name);
        // A crash leaves a recognizable working copy and the original source.
        Path pending = Files.createTempFile(directory, ".beleg-", ".part");
        try {
            try (var input = Files.newInputStream(file.source()); var output = Files.newOutputStream(pending)) {
                input.transferTo(output);
            }
            String hash = file.hash();
            verify(hash, pending);
            if (bounds != null) {
                hash = ReceiptCrop.apply(pending, file, bounds);
                verify(hash, pending);
            }
            try (var channel = FileChannel.open(pending, WRITE)) { channel.force(true); }
            int dot = name.lastIndexOf('.');
            for (int n = 1; ; n++) {
                String candidate = n == 1 ? name : name.substring(0, dot) + "_" + n + name.substring(dot);
                if (reserved.contains(candidate.toLowerCase(Locale.ROOT))) continue;
                try { return new Copy(Files.move(pending, directory.resolve(candidate)), hash); }
                catch (FileAlreadyExistsException ignored) { /* Try the next free filename. */ }
            }
        } catch (IOException | RuntimeException ex) {
            throw new IOException("Arbeitskopie unter " + pending + " prüfen. " + ex.getMessage(), ex);
        }
    }

    private static void verify(String hash, Path path) throws IOException {
        if (!hash.equals(ReceiptFile.hash(path))) throw new IOException("Dateiinhalt hat sich geändert: " + path);
    }
}
