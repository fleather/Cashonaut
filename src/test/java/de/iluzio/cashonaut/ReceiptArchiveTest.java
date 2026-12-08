package de.iluzio.cashonaut;

import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class ReceiptArchiveTest extends PotFixture {
    @TempDir Path dir;
    final ReceiptData data = ReceiptData.parse("REWE / Markt: № 1", DATE.toString(), "42,85", "EUR", null);
    final Entry entry = entry("-42.850", "EUR", Status.BOOKED);
    final Ledger ledger = pots.merge(fetch("100", entry)).assign(entry.id(), holiday);
    final Archive archive = new Archive(List.of(login), List.of(ledger));
    final BookingRef ref = new BookingRef(ledger.id(), entry.id());

    static Path image(Path path, int color) throws IOException {
        var image = new BufferedImage(10, 10, BufferedImage.TYPE_INT_RGB);
        image.setRGB(1,1,color);
        String format = path.toString().endsWith(".png") ? "png" : "jpg";
        assertTrue(ImageIO.write(image, format, path.toFile()));
        return path;
    }

    ReceiptFile source(String name, int color) throws IOException {
        return ReceiptFile.inspect(image(dir.resolve(name), color));
    }

    WorkbookStore store() throws IOException {
        var store = new WorkbookStore(dir.resolve("Konten.xlsx"));
        store.load();
        store.save(archive);
        return store;
    }

    @Test void archivesTheOriginalPixelRegionInBothFormatsAndRecognizesTheOriginalOnRetry() throws Exception {
        var files = new ReceiptArchive(dir.resolve("belege"));
        var bounds = new ReceiptBounds(215, 307, 411, 510);
        var cropped = ReceiptData.parse("Markt", DATE.toString(), "42,85", "EUR", bounds);
        for (String extension : List.of("png", "jpeg")) {
            var original = new BufferedImage(101, 57, BufferedImage.TYPE_INT_RGB);
            for (int y = 0; y < 57; y++) {
                for (int x = 0; x < 101; x++) original.setRGB(x, y, (2 * x) << 16 | (4 * y) << 8);
            }
            Path path = dir.resolve("foto." + extension);
            assertTrue(ImageIO.write(original, extension, path.toFile()));
            var file = ReceiptFile.inspect(path);
            var duplicate = ReceiptFile.inspect(Files.copy(path, dir.resolve("kopie." + extension)));
            // Normalized bounds round outwards to [21, 64) x [17, 47).
            var result = files.importAll(archive, List.of(new ReceiptArchive.Item(file, cropped, null)), unused -> fail());
            assertTrue(result.outcomes().get(path).archived(), result.outcomes().get(path).message());
            assertFalse(Files.exists(path));
            Path target = result.outcomes().get(path).copy();
            assertEquals(extension, ReceiptFile.inspect(target).extension());
            var image = ImageIO.read(target.toFile());
            assertEquals(43, image.getWidth());
            assertEquals(30, image.getHeight());
            if (extension.equals("png")) {
                for (int y = 0; y < image.getHeight(); y++) {
                    for (int x = 0; x < image.getWidth(); x++)
                        assertEquals(original.getRGB(x + 21, y + 17), image.getRGB(x, y));
                }
            }
            var reopened = new ReceiptArchive(dir.resolve("belege"));
            assertEquals(target, reopened.contents().get(duplicate.hash()));
            assertEquals(target, reopened.contents().get(ReceiptFile.hash(target)));
            var retry = reopened.importAll(archive, List.of(new ReceiptArchive.Item(duplicate, cropped, null)), unused -> fail());
            assertTrue(retry.outcomes().get(duplicate.source()).message().contains("Duplikat"));
            assertTrue(Files.exists(duplicate.source()));
        }
    }

    @Test void fullFrameKeepsOriginalBytesAndChangedCropPreventsSourceDeletion() throws Exception {
        var files = new ReceiptArchive(dir.resolve("belege"));
        var full = ReceiptData.parse("", "", "", "", new ReceiptBounds(0, 0, 1000, 1000));
        var first = source("full.jpg", 123);
        var result = files.importAll(archive, List.of(new ReceiptArchive.Item(first, full, null)), unused -> fail());
        assertEquals(first.hash(), ReceiptFile.hash(result.outcomes().get(first.source()).copy()));

        var second = source("crop.png", 432);
        var cropped = ReceiptData.parse("Markt", DATE.toString(), "42,85", "EUR", new ReceiptBounds(0, 0, 500, 300));
        var damaged = files.importAll(archive, List.of(new ReceiptArchive.Item(second, cropped, ref)), next ->
                Files.writeString(files.resolve(second.filename(cropped, false)), "beschädigt"));
        assertTrue(damaged.outcomes().get(second.source()).needsAttention());
        assertFalse(damaged.outcomes().get(second.source()).archived());
        assertEquals(second.hash(), ReceiptFile.hash(second.source()));
    }

    @Test void linkedAndUnlinkedCopiesVerifiedBeforeCleanupDuplicatesAndSkippedSourcesSurvive() throws Exception {
        WorkbookStore store = store();
        var files = new ReceiptArchive(store.receiptDirectory());
        var first = source("photo.png", 123);
        var second = source("photo2.jpeg", 456);
        Path skipped = image(dir.resolve("nicht-ausgewählt.png"), 789);
        byte[] firstBytes = Files.readAllBytes(first.source()), secondBytes = Files.readAllBytes(second.source());
        var duplicate = ReceiptFile.inspect(Files.copy(first.source(), dir.resolve("kopie.png")));
        var items = List.of(new ReceiptArchive.Item(first, data, ref),
                new ReceiptArchive.Item(second, ReceiptData.EMPTY, null), new ReceiptArchive.Item(duplicate, data, null));
        var result = files.importAll(archive, items, next -> {
            assertTrue(Files.exists(first.source()));
            assertTrue(Files.exists(second.source()));
            assertArrayEquals(firstBytes, Files.readAllBytes(files.resolve(next.ledgers().getFirst().entries().getFirst().receipt())));
            store.save(next);
        });
        String linked = first.filename(data, false);
        assertEquals("2026-11-12_42.85_EUR_REWE_Markt_1.png", linked);
        String alone = second.filename(ReceiptData.EMPTY, true);
        assertTrue(alone.endsWith("UNVERKNUEPFT.jpeg"));
        assertTrue(alone.contains("Datum-unbekannt"));
        assertArrayEquals(secondBytes, Files.readAllBytes(files.resolve(alone)));
        assertFalse(Files.exists(first.source()));
        assertFalse(Files.exists(second.source()));
        assertTrue(Files.exists(skipped));
        assertArrayEquals(firstBytes, Files.readAllBytes(duplicate.source()));
        assertTrue(result.outcomes().get(duplicate.source()).message().contains("Duplikat"));
        assertEquals(result.archive(), store.load());
        assertEquals(archive.replace(ledger.attachReceipt(entry.id(), linked)), result.archive());
        byte[] workbook = Files.readAllBytes(dir.resolve("Konten.xlsx"));
        files.importAll(result.archive(), List.of(new ReceiptArchive.Item(duplicate, data, null)), unused -> fail());
        assertTrue(Files.exists(duplicate.source()));
        assertArrayEquals(workbook, Files.readAllBytes(dir.resolve("Konten.xlsx")));
        assertEquals(2, files.contents().size());
    }

    @Test void collisionsDoNotOverwriteDanglingReferencesOrFilesAndOrphansBlockRetry() throws Exception {
        var files = new ReceiptArchive(dir.resolve("belege"));
        var first = source("a.png", 1);
        String base = first.filename(data, true);
        Archive dangling = archive.replace(ledger.attachReceipt(entry.id(), base));
        var result = files.importAll(dangling, List.of(new ReceiptArchive.Item(first, data, null)), unused -> fail());
        assertEquals(dangling, result.archive());
        assertFalse(Files.exists(dir.resolve("belege").resolve(base)));
        String secondName = base.replace(".png", "_2.png");
        byte[] valid = Files.readAllBytes(files.resolve(secondName));
        var next = source("b.png", 2);
        files.importAll(dangling, List.of(new ReceiptArchive.Item(next, data, null)), unused -> fail());
        assertArrayEquals(valid, Files.readAllBytes(files.resolve(secondName)));
        assertTrue(Files.exists(files.resolve(base.replace(".png", "_3.png"))));

        var pending = source("stale.png", 333);
        var other = source("unverknuepft.png", 334);
        var item = new ReceiptArchive.Item(pending, data, ref);
        var failed = files.importAll(archive, List.of(item, new ReceiptArchive.Item(other, data, null)), unused -> {
            throw new IOException("Schreibfehler");
        });
        assertTrue(failed.outcomes().get(pending.source()).message().contains(pending.filename(data, false)));
        assertTrue(failed.outcomes().get(pending.source()).message().contains("Schreibfehler"));
        assertEquals(archive, failed.archive());
        assertTrue(Files.exists(pending.source()));
        assertFalse(Files.exists(other.source()));
        var retry = files.importAll(archive, List.of(item), unused -> fail());
        assertTrue(retry.outcomes().get(pending.source()).message().contains("Duplikat"));
        assertTrue(Files.exists(pending.source()));
    }

    @Test void staleOrConflictingBookingsAreRejectedBeforeCopy() throws Exception {
        var first = source("a.png", 1);
        var second = source("b.png", 2);
        Path folder = dir.resolve("belege");
        var files = new ReceiptArchive(folder);
        var item = new ReceiptArchive.Item(first, data, ref);
        assertThrows(IllegalArgumentException.class, () -> files.importAll(archive,
                List.of(item, new ReceiptArchive.Item(second, data, ref)), unused -> fail()));
        assertThrows(IllegalArgumentException.class, () -> files.importAll(archive.replace(ledger.attachReceipt(entry.id(), "Alt.png")),
                List.of(item), unused -> fail()));
        files.importAll(archive, List.of(), unused -> fail());
        assertFalse(Files.exists(folder));
        assertTrue(Files.exists(first.source()));
        assertTrue(Files.exists(second.source()));
    }

    @Test void changedSourceOrCopyFailureNeverDeletesSource() throws Exception {
        var first = source("wurde-geaendert.png", 66);
        image(first.source(), 77);
        var files = new ReceiptArchive(dir.resolve("belege"));
        var result = files.importAll(archive, List.of(new ReceiptArchive.Item(first, data, ref)), unused -> fail());
        assertTrue(result.outcomes().get(first.source()).message().contains("Arbeitskopie"));
        assertTrue(result.outcomes().get(first.source()).message().contains("geändert"));
        assertTrue(Files.exists(first.source()));
        assertTrue(files.contents().isEmpty());
    }

    @Test void interruptionAfterCopyLeavesSourceAndReportsCopyOnRetry() throws Exception {
        var store = store();
        var files = new ReceiptArchive(store.receiptDirectory());
        var first = source("beleg.png", 1);
        var item = new ReceiptArchive.Item(first, data, ref);
        assertThrows(SimulatedCrash.class, () -> files.importAll(archive, List.of(item), next -> { throw new SimulatedCrash(); }));
        assertEquals(archive, store.load());
        assertTrue(Files.exists(first.source()));
        assertEquals(first.hash(), ReceiptFile.hash(files.resolve(first.filename(data, false))));
        var retry = files.importAll(archive, List.of(item), store::save);
        assertTrue(retry.outcomes().get(first.source()).message().contains("Duplikat"));
        assertTrue(Files.exists(first.source()));
    }
    private static class SimulatedCrash extends Error {}

    @Test void aReplacedSourceAfterSaveIsReportedAndSuccessfulLinkSurvives() throws Exception {
        var store = store();
        var files = new ReceiptArchive(store.receiptDirectory());
        var first = source("a.png", 123);
        var result = files.importAll(archive, List.of(new ReceiptArchive.Item(first, data, ref)), next -> {
            store.save(next);
            image(first.source(), 456);
        });
        assertTrue(result.outcomes().get(first.source()).message().contains(first.source().toString()));
        assertTrue(Files.exists(first.source()));
        assertNotEquals(first.hash(), ReceiptFile.hash(first.source()));
        assertEquals(result.archive(), store.load());
        assertEquals(first.hash(), ReceiptFile.hash(files.resolve(first.filename(data, false))));
    }

    @Test void importWorksAcrossFileSystems() throws Exception {
        var store = store();
        var files = new ReceiptArchive(store.receiptDirectory());
        var local = source("scan.png", 123);
        try (var sourceFs = FileSystems.newFileSystem(dir.resolve("other.zip"), Map.of("create", "true"))) {
            var path = Files.copy(local.source(), sourceFs.getPath("/scan.png"));
            var foreign = ReceiptFile.inspect(path);
            var result = files.importAll(archive, List.of(new ReceiptArchive.Item(foreign, data, ref)), store::save);
            assertTrue(result.outcomes().get(path).archived());
            assertFalse(Files.exists(path));
            assertEquals(local.hash(), ReceiptFile.hash(result.outcomes().get(path).copy()));
            assertEquals(result.archive(), store.load());
        }
    }

    @Test void failedSourceDeletionPreservesCommittedLinkAndNamesTheRemainingOriginal() throws Exception {
        Path inbox = Files.createDirectory(dir.resolve("eingang"));
        org.junit.jupiter.api.Assumptions.assumeTrue(Files.getFileStore(inbox).supportsFileAttributeView("posix"));
        var image = ReceiptFile.inspect(image(inbox.resolve("beleg.png"), 123));
        var store = store();
        var permissions = Files.getPosixFilePermissions(inbox);
        try {
            Files.setPosixFilePermissions(inbox, java.nio.file.attribute.PosixFilePermissions.fromString("r-xr-xr-x"));
            org.junit.jupiter.api.Assumptions.assumeFalse(Files.isWritable(inbox));
            var files = new ReceiptArchive(store.receiptDirectory());
            var result = files.importAll(archive, List.of(new ReceiptArchive.Item(image, data, ref)), store::save);
            var outcome = result.outcomes().get(image.source());
            assertTrue(outcome.archived());
            assertTrue(outcome.needsAttention());
            assertTrue(outcome.message().contains(image.source().toString()));
            assertEquals(image.hash(), ReceiptFile.hash(image.source()));
            assertEquals(image.hash(), ReceiptFile.hash(outcome.copy()));
            assertEquals(result.archive(), store.load());
        } finally { Files.setPosixFilePermissions(inbox, permissions); }
    }

    @Test void staleWorkbookWriterKeepsCopyAndSourceWithoutOverwritingConcurrentBankChanges() throws Exception {
        var store = store();
        var files = new ReceiptArchive(store.receiptDirectory());
        var first = source("a.png", 5);
        var concurrent = new WorkbookStore(dir.resolve("Konten.xlsx"));
        Archive before = concurrent.load();
        var changed = before.replace(ledger.createPot("Parallel"));
        concurrent.save(changed);
        var result = files.importAll(before, List.of(new ReceiptArchive.Item(first, data, ref)), store::save);
        assertTrue(result.outcomes().get(first.source()).message().contains("extern geändert"));
        assertTrue(Files.exists(first.source()));
        assertEquals(changed, store.load());
        assertEquals(first.hash(), ReceiptFile.hash(files.resolve(first.filename(data, false))));
    }
}
