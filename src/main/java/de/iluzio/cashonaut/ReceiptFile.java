package de.iluzio.cashonaut;

import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import javax.imageio.*;
import javax.imageio.stream.FileImageInputStream;
import javax.imageio.stream.MemoryCacheImageInputStream;

record ReceiptFile(Path source, String hash, String extension) {
    static boolean supported(Path file) {
        return file.getFileName().toString().toLowerCase(Locale.ROOT).matches(".*\\.(jpe?g|png)");
    }

    static ReceiptFile inspect(Path path) throws IOException {
        if (!supported(path) || !Files.isRegularFile(path))
            throw new IOException("Bitte eine lesbare JPEG- oder PNG-Datei auswählen.");
        String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
        String extension = name.substring(name.lastIndexOf('.') + 1);
        var sha = digest();
        try (var bytes = new DigestInputStream(Files.newInputStream(path), sha);
             var input = new MemoryCacheImageInputStream(bytes)) {
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) throw new IOException("Das Bildformat ist nicht lesbar.");
            var reader = readers.next();
            try {
                String format = reader.getFormatName();
                if (!format.equalsIgnoreCase(extension.equals("jpg") ? "jpeg" : extension))
                    throw new IOException("Dateiendung und Bildformat stimmen nicht überein.");
                reader.setInput(input);
                reader.getWidth(0);
                reader.getHeight(0);
            } finally { reader.dispose(); }
            // The image reader may buffer past the header. Those bytes are already in the digest.
            bytes.transferTo(OutputStream.nullOutputStream());
        }
        return new ReceiptFile(path, HexFormat.of().formatHex(sha.digest()), extension);
    }

    static BufferedImage preview(Path path, int width, int height, ReceiptBounds bounds) throws IOException {
        try (var input = new FileImageInputStream(path.toFile())) {
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) throw new IOException("Keine Bildvorschau verfügbar.");
            var reader = readers.next();
            try {
                reader.setInput(input);
                var options = reader.getDefaultReadParam();
                int sourceWidth = reader.getWidth(0), sourceHeight = reader.getHeight(0);
                if (bounds != null) {
                    var region = bounds.pixels(sourceWidth, sourceHeight);
                    options.setSourceRegion(region);
                    sourceWidth = region.width;
                    sourceHeight = region.height;
                }
                int step = Math.max(1, (int) Math.ceil(Math.max((double) sourceWidth / width,
                        (double) sourceHeight / height)));
                options.setSourceSubsampling(step, step, 0, 0);
                return reader.read(0, options);
            } finally { reader.dispose(); }
        }
    }

    static MessageDigest digest() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException e) { throw new AssertionError(e); }
    }

    static String hash(Path path) throws IOException {
        var sha = digest();
        try (var input = new DigestInputStream(Files.newInputStream(path), sha)) {
            input.transferTo(OutputStream.nullOutputStream());
        }
        return HexFormat.of().formatHex(sha.digest());
    }

    String filename(ReceiptData data, boolean unlinked) {
        String merchant = data.merchant().replaceAll("[^\\p{L}\\p{N}]+", "_").replaceAll("^_+|_+$", "");
        if (merchant.codePointCount(0, merchant.length()) > 32)
            merchant = merchant.substring(0, merchant.offsetByCodePoints(0, 32));
        return String.join("_", data.date() == null ? "Datum-unbekannt" : data.date().toString(),
                data.total() == null ? "Betrag-unbekannt" : data.total().toPlainString(),
                data.currency().isEmpty() ? "Waehrung-unbekannt" : data.currency(),
                merchant.isEmpty() ? "Haendler-unbekannt" : merchant)
                + (unlinked ? "_UNVERKNUEPFT" : "") + "." + extension;
    }
}
