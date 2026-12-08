package de.iluzio.cashonaut;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.function.*;

final class ReceiptAnalysis {
    record Update(int index, ReceiptFile file, ReceiptData data, String status, boolean finished) {}

    static void run(List<Path> paths, ReceiptArchive files, ReceiptRecognizer recognizer,
                    BooleanSupplier cancelled, Consumer<Update> progress) throws IOException, InterruptedException {
        var known = files.contents();
        for (int index = 0; index < paths.size(); index++) {
            if (cancelled.getAsBoolean()) return;
            Path path = paths.get(index);
            progress.accept(new Update(index, null, null, "Bild wird geprüft …", false));
            ReceiptFile file = null;
            ReceiptData data = ReceiptData.EMPTY;
            String message;
            try {
                var inspected = ReceiptFile.inspect(path);
                Path duplicate = known.putIfAbsent(inspected.hash(), path);
                if (duplicate != null) message = "Duplikat von " + duplicate;
                else {
                    file = inspected;
                    if (cancelled.getAsBoolean()) return;
                    progress.accept(new Update(index, null, null, "Erkennung läuft …", false));
                    data = recognizer.read(file);
                    message = data.searchable() && !data.merchant().isEmpty() ? "Erkannt" : "Teilweise erkannt";
                    if (data.bounds() == null) message += " · ohne Belegrahmen";
                }
            } catch (IOException | RuntimeException ex) {
                message = ex.getMessage() == null ? "Bildanalyse fehlgeschlagen" : ex.getMessage();
            }
            progress.accept(new Update(index, file, data, message, true));
        }
    }
}
