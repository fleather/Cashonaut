package de.homebanking;

import com.google.gson.*;
import java.io.*;
import java.net.URI;
import java.net.http.*;
import java.nio.channels.*;
import java.security.DigestInputStream;
import org.apache.commons.codec.binary.Base64InputStream;
import java.time.Duration;
import java.util.*;

@FunctionalInterface
interface ReceiptRecognizer {
    ReceiptData read(ReceiptFile file) throws IOException, InterruptedException;
}

final class OpenAIReceipts implements ReceiptRecognizer {
    private static final Gson JSON = new Gson();
    private static final URI ENDPOINT = URI.create("https://api.openai.com/v1/responses");
    private final ProgramSettings settings;
    private static final HttpClient CLIENT = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();

    static ReceiptRecognizer configured() {
        try { return new OpenAIReceipts(ProgramSettings.load(ProgramSettings.node())); }
        catch (RuntimeException ex) {
            return file -> { throw new IOException("Einstellungen nicht verfügbar · bitte manuell eingeben."); };
        }
    }

    OpenAIReceipts(ProgramSettings settings) {
        this.settings = settings;
    }

    @Override public ReceiptData read(ReceiptFile file) throws IOException, InterruptedException {
        if (settings.key().isBlank() || settings.model().isBlank())
            throw new IOException("Manuelle Eingabe · API-Schlüssel oder Modell fehlt.");
        if (!settings.key().matches("[!-~]+")) throw new IOException("API-Schlüssel in den Programmeinstellungen prüfen.");
        var request = HttpRequest.newBuilder(ENDPOINT).timeout(Duration.ofSeconds(90))
                .header("Content-Type", "application/json").header("Authorization", "Bearer " + settings.key())
                .POST(requestBody(settings.model(), file)).build();
        var response = CLIENT.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) throw new IOException("OpenAI meldet HTTP " + response.statusCode()
                + " · Schlüssel, Modell und Verbindung prüfen.");
        return parseResponse(response.body());
    }

    static HttpRequest.BodyPublisher requestBody(String model, ReceiptFile file) {
        var fields = List.of("merchant", "date", "total", "currency");
        var properties = new LinkedHashMap<String,Object>();
        fields.forEach(key -> properties.put(key, Map.of("type", List.of("string", "null"))));
        var schema = Map.of("type", "object", "properties", properties, "required", fields, "additionalProperties", false);
        var format = Map.of("type", "json_schema", "name", "receipt", "strict", true, "schema", schema);
        var prompt = "Lies Händler, Kaufdatum (YYYY-MM-DD), Gesamtbetrag (Dezimalzahl ohne Tausendertrennzeichen) "
                + "und Währung (ISO-Code) vom Kassenbeleg ab. Unbekannte oder unleserliche Felder ergeben null.";
        var instruction = JSON.toJson(Map.of("type", "input_text", "text", prompt));
        var mime = file.extension().equals("png") ? "image/png" : "image/jpeg";
        // Stream the data URL between JSON fragments so large scanner images need no full-size heap buffers.
        String prefix = "{\"input\":[{\"role\":\"user\",\"content\":[" + instruction
                + ",{\"type\":\"input_image\",\"image_url\":\"data:" + mime + ";base64,";
        String suffix = "\"}]}],\"model\":" + JSON.toJson(model) + ",\"store\":false,\"text\":"
                + JSON.toJson(Map.of("format", format)) + "}";
        return HttpRequest.BodyPublishers.concat(HttpRequest.BodyPublishers.ofString(prefix),
                HttpRequest.BodyPublishers.ofInputStream(() -> imageStream(file)), HttpRequest.BodyPublishers.ofString(suffix));
    }

    private static InputStream imageStream(ReceiptFile file) {
        try {
            var channel = FileChannel.open(file.source());
            try {
                var sha = ReceiptFile.digest();
                var input = Channels.newInputStream(channel);
                new DigestInputStream(input, sha).transferTo(OutputStream.nullOutputStream());
                if (!file.hash().equals(HexFormat.of().formatHex(sha.digest())))
                    throw new IOException("Quelldatei seit der Auswahl geändert.");
                channel.position(0);
                return new Base64InputStream(input, true, 0, null);
            } catch (IOException | RuntimeException ex) {
                channel.close();
                throw ex;
            }
        } catch (IOException ex) { throw new UncheckedIOException(ex); }
    }

    static ReceiptData parseResponse(String response) throws IOException {
        try {
            var root = JsonParser.parseString(response).getAsJsonObject();
            if ("completed".equals(field(root, "status"))) {
                for (var item : root.getAsJsonArray("output")) {
                    var message = item.getAsJsonObject();
                    if (!"message".equals(field(message, "type"))) continue;
                    for (var part : message.getAsJsonArray("content")) {
                        var content = part.getAsJsonObject();
                        if (!"output_text".equals(field(content, "type"))) continue;
                        var data = JsonParser.parseString(field(content, "text")).getAsJsonObject();
                        return ReceiptData.extracted(field(data,"merchant"), field(data,"date"),
                                field(data,"total"), field(data,"currency"));
                    }
                }
            }
        } catch (RuntimeException invalid) {
            // The raw response may contain receipt details. Keep it out of errors and logs.
        }
        throw new IOException("Keine gültigen Belegdaten erhalten · bitte manuell eingeben.");
    }

    private static String field(JsonObject object, String name) {
        var value = object.get(name);
        return value == null || value.isJsonNull() ? "" : value.getAsString();
    }
}
