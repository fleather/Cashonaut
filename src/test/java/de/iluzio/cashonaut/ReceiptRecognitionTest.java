package de.iluzio.cashonaut;

import com.google.gson.*;
import java.io.*;
import java.math.BigDecimal;
import java.nio.file.*;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Flow;
import java.nio.ByteBuffer;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class ReceiptRecognitionTest {
    @TempDir Path dir;

    private static String response(String extracted) {
        return new Gson().toJson(Map.of("status", "completed", "output", List.of(Map.of("type", "reasoning"),
                Map.of("type", "message", "content", List.of(Map.of("type", "output_text", "text", extracted))))));
    }

    @Test void apiRequestContainsOnlyModelExtractionSchemaInstructionAndImage() throws Exception {
        Path source = ReceiptArchiveTest.image(dir.resolve("image.png"), 123);
        var file = ReceiptFile.inspect(source);
        var subscriber = HttpResponse.BodySubscribers.ofString(StandardCharsets.UTF_8);
        var publisher = OpenAIReceipts.requestBody("test-model", file);
        publisher.subscribe(new Flow.Subscriber<ByteBuffer>() {
            public void onSubscribe(Flow.Subscription s) { subscriber.onSubscribe(s); }
            public void onNext(ByteBuffer data) { subscriber.onNext(List.of(data)); }
            public void onError(Throwable error) { subscriber.onError(error); }
            public void onComplete() { subscriber.onComplete(); }
        });
        String body = subscriber.getBody().toCompletableFuture().get(5, TimeUnit.SECONDS);
        var root = JsonParser.parseString(body).getAsJsonObject();
        assertEquals(Set.of("input", "store", "model", "text"), root.keySet());
        assertFalse(root.get("store").getAsBoolean());
        assertEquals("test-model", root.get("model").getAsString());
        var message = root.getAsJsonArray("input").get(0).getAsJsonObject();
        assertEquals("user", message.get("role").getAsString());
        var content = message.getAsJsonArray("content");
        assertEquals(2, content.size());
        assertEquals("data:image/png;base64," + Base64.getEncoder().encodeToString(Files.readAllBytes(source)),
                content.get(1).getAsJsonObject().get("image_url").getAsString());
        assertTrue(content.get(0).getAsJsonObject().get("text").getAsString().contains("unleserliche"));
        var format = root.getAsJsonObject("text").getAsJsonObject("format");
        assertTrue(format.get("strict").getAsBoolean());
        assertEquals(Set.of("merchant", "date", "total", "currency", "bounds"),
                format.getAsJsonObject("schema").getAsJsonObject("properties").keySet());
        var schema = format.getAsJsonObject("schema");
        var box = schema.getAsJsonObject("properties").getAsJsonObject("bounds");
        assertTrue(schema.getAsJsonArray("required").contains(new JsonPrimitive("bounds")));
        assertEquals(Set.of("x", "y", "w", "h"), box.getAsJsonObject("properties").keySet());
        var data = OpenAIReceipts.parseResponse(response("""
                {"merchant":"Müller","date":"2026-03-01","total":"42.85000000001","currency":"EUR",
                 "bounds":{"x":23,"y":110,"w":950,"h":700}}"""));
        assertEquals(new ReceiptBounds(23,110,950,700), data.bounds());
        assertEquals(LocalDate.of(2026,3,1), data.date());
        assertEquals(new BigDecimal("42.85000000001"), data.total());
    }

    @Test void unknownAndInvalidFieldsRetainOtherValuesAndInvalidResponsesPermitManualInput() throws Exception {
        var partial = OpenAIReceipts.parseResponse(response("""
                {"merchant":null,"date":"2026-02-31","total":"12,55","currency":"eur"}"""));
        assertEquals("", partial.merchant());
        assertNull(partial.date());
        assertEquals(new BigDecimal("12.55"), partial.total());
        assertEquals("EUR", partial.currency());
        assertNull(partial.bounds());
        for (String bounds : List.of("null", "[]", "false", "{}", "{\"x\":3,\"y\":2,\"w\":0,\"h\":20}",
                "{\"x\":-1,\"y\":0,\"w\":50,\"h\":20}", "{\"x\":900,\"y\":2,\"w\":400,\"h\":20}",
                "{\"x\":0,\"y\":2,\"w\":3.5,\"h\":20}", "{\"x\":0,\"y\":2,\"w\":\"5\",\"h\":20}",
                "{\"x\":0,\"y\":2,\"w\":20000000000,\"h\":20}")) {
            var parsed = OpenAIReceipts.parseResponse(response("{\"merchant\":\"Markt\",\"total\":\"7.99\",\"bounds\":" + bounds + "}"));
            assertNull(parsed.bounds(), bounds);
            assertEquals("Markt", parsed.merchant());
            assertEquals(new BigDecimal("7.99"), parsed.total());
        }
        var invalid = OpenAIReceipts.parseResponse(response("""
                {"merchant":"Shop","date":null,"total":"?","currency":"?"}"""));
        assertEquals("Shop", invalid.merchant());
        assertNull(invalid.total());
        assertEquals("", invalid.currency());
        for (String body : List.of("{}", "garbage", response("{"), "{\"status\":\"incomplete\"}",
                "{\"status\":\"completed\",\"output\":[{\"type\":\"message\",\"content\":[{\"type\":\"refusal\"}]}]}"))
            assertThrows(IOException.class, () -> OpenAIReceipts.parseResponse(body));
        var file = ReceiptFile.inspect(ReceiptArchiveTest.image(dir.resolve("manual.png"), 12));
        var ai = new OpenAIReceipts(new ProgramSettings("", "model"));
        assertThrows(IOException.class, () -> ai.read(file));
    }

    @Test void analysisKeepsEachImageAndNeverWritesOrRepeatsAiOnLocalSearch() throws Exception {
        var sample = new PotFixture();
        var entry = PotFixture.entry("-12.55", "EUR", Status.BOOKED);
        var archive = new Archive(List.of(sample.login), List.of(sample.pots.merge(PotFixture.fetch("100", entry))));
        var store = new WorkbookStore(dir.resolve("data.xlsx"));
        store.load();
        store.save(archive);
        byte[] before = Files.readAllBytes(dir.resolve("data.xlsx"));
        var files = new ReceiptArchive(store.receiptDirectory());
        var ok = ReceiptArchiveTest.image(dir.resolve("ok.png"), 1);
        var failed = ReceiptArchiveTest.image(dir.resolve("offline.png"), 2);
        var dup = Files.copy(ok, dir.resolve("kopie.png"));
        var broken = Files.writeString(dir.resolve("fehler.jpg"), "kein Belegbild");
        var paths = List.of(ok, failed, dup, broken);
        var model = new ReceiptImportTable(archive, paths);
        var calls = new AtomicInteger();
        ReceiptAnalysis.run(paths, files, file -> {
            calls.incrementAndGet();
            if (file.source().equals(failed)) throw new IOException("Netzwerkfehler");
            return ReceiptData.parse("Laden", PotFixture.DATE.toString(), "12.55", "EUR", null);
        }, () -> false, update -> {
            if (update.finished()) model.ready(update.index(), update.file(), update.data(), update.status());
        });
        assertEquals(4, model.getRowCount());
        assertEquals(2, calls.get());
        assertEquals(ImportChoice.LINK, model.getValueAt(0,8));
        assertTrue(model.getValueAt(0,6).toString().contains("ohne Belegrahmen"));
        assertEquals("Netzwerkfehler", model.getValueAt(1,6));
        assertTrue(model.isCellEditable(1,2));
        model.setValueAt(PotFixture.DATE.toString(), 1, 2);
        model.setValueAt("12,55", 1, 3);
        model.setValueAt("eur", 1, 4);
        model.searchAgain();
        assertEquals(2, calls.get());
        assertTrue(model.getValueAt(1,7).toString().contains("Konflikt"));
        assertFalse(model.isCellEditable(2,8));
        assertFalse(model.isCellEditable(3,8));
        assertTrue(model.getValueAt(2,6).toString().contains("Duplikat"));
        assertTrue(model.getValueAt(3,6).toString().contains("Bildformat"));
        assertTrue(paths.stream().allMatch(Files::exists));
        assertArrayEquals(before, Files.readAllBytes(dir.resolve("data.xlsx")));
        assertFalse(Files.exists(store.receiptDirectory()));
        assertEquals(5, ReceiptFile.preview(ok, 5, 5, null).getWidth());
        var cancelled = new AtomicBoolean();
        ReceiptAnalysis.run(paths, files, file -> {
            assertFalse(cancelled.getAndSet(true));
            return ReceiptData.EMPTY;
        }, cancelled::get, update -> {});
        assertTrue(cancelled.get());
        assertFalse(Files.exists(store.receiptDirectory()));
    }

    @Test void settingsSurviveProcessRestartInAnIsolatedPreferencesRoot() throws Exception {
        runPreferencesProcess("save");
        runPreferencesProcess("read");
    }

    private void runPreferencesProcess(String action) throws Exception {
        var process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-Djava.util.prefs.userRoot=" + dir, "-cp", System.getProperty("java.class.path"),
                PreferencesProbe.class.getName(), action).redirectErrorStream(true).start();
        assertTrue(process.waitFor(15, TimeUnit.SECONDS));
        assertEquals(0, process.exitValue(), new String(process.getInputStream().readAllBytes()));
    }

    public static class PreferencesProbe {
        public static void main(String[] args) throws Exception {
            String bankField = "bank:" + "Feld / Ä, 📄".repeat(900);
            var columns = new BookingColumnLayout(List.of("core:AMOUNT", bankField, "core:RECEIPT"), Set.of(bankField),
                    Map.of(bankField, new BookingColumnStyle(BookingColumnStyle.FontStyle.ITALIC, true, true)));
            var example = new ProgramSettings("test-only-preference-value", "chosen-model", columns, List.of(CsvProfileTest.example()));
            if (args[0].equals("save")) {
                var prefs = ProgramSettings.node();
                prefs.put("bookingColumnLayout", "columns-old");
                var old = prefs.node("columns-old");
                old.putInt("count", 1);
                old.putByteArray("0", """
                        {"order":["core:AMOUNT"],"hidden":["core:IBAN"]}
                        """.getBytes(StandardCharsets.UTF_8));
                assertEquals(new BookingColumnLayout(List.of("core:AMOUNT"), Set.of("core:IBAN")),
                        BookingColumnLayout.load(prefs));
                example.save(prefs);
            }
            var loaded = ProgramSettings.load(ProgramSettings.node());
            if (!example.equals(loaded) || loaded.toString().contains(example.key())) throw new AssertionError();
        }
    }
}
