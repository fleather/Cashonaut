package de.iluzio.cashonaut;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.*;
import java.security.DigestOutputStream;
import java.util.HexFormat;
import javax.imageio.*;
import javax.imageio.metadata.IIOMetadataNode;
import javax.imageio.stream.FileImageInputStream;

final class ReceiptCrop {
    private static final String METADATA = "javax_imageio_1.0";
    private static final String HASH_PREFIX = "Cashonaut-Quelle-SHA256=";

    /** Replace the verified working copy with the crop and return the hash of the encoded bytes. */
    static String apply(Path pending, ReceiptFile file, ReceiptBounds bounds) throws IOException {
        BufferedImage crop;
        try (var input = new FileImageInputStream(pending.toFile())) {
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) throw new IOException("Belegbild nicht lesbar.");
            var reader = readers.next();
            try {
                reader.setInput(input);
                int width = reader.getWidth(0), height = reader.getHeight(0);
                var region = bounds.pixels(width, height);
                if (region.width == width && region.height == height) return file.hash();
                var options = reader.getDefaultReadParam();
                options.setSourceRegion(region);
                crop = reader.read(0, options);
            } finally { reader.dispose(); }
        }

        var writer = ImageIO.getImageWritersByFormatName(file.extension()).next();
        var digest = ReceiptFile.digest();
        try (var bytes = new DigestOutputStream(Files.newOutputStream(pending), digest);
             var output = ImageIO.createImageOutputStream(bytes)) {
            writer.setOutput(output);
            var options = writer.getDefaultWriteParam();
            if (!file.extension().equals("png")) {
                options.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
                options.setCompressionQuality(0.95f);
            }
            var metadata = writer.getDefaultImageMetadata(ImageTypeSpecifier.createFromRenderedImage(crop), options);
            var tree = new IIOMetadataNode(METADATA);
            var labels = new IIOMetadataNode("Text");
            tree.appendChild(labels);
            var entry = new IIOMetadataNode("TextEntry");
            labels.appendChild(entry);
            entry.setAttribute("keyword", "Comment");
            entry.setAttribute("value", HASH_PREFIX + file.hash());
            metadata.mergeTree(METADATA, tree);
            writer.write(null, new IIOImage(crop, null, metadata), options);
        } finally { writer.dispose(); }
        return HexFormat.of().formatHex(digest.digest());
    }

    /** A cropped archive image carries its source hash for duplicate checks after a restart. */
    static String sourceHash(Path path) {
        try (var input = new FileImageInputStream(path.toFile())) {
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) return null;
            var reader = readers.next();
            try {
                reader.setInput(input);
                var metadata = reader.getImageMetadata(0);
                if (metadata == null || !metadata.isStandardMetadataFormatSupported()) return null;
                var tree = (IIOMetadataNode) metadata.getAsTree(METADATA);
                var entries = tree.getElementsByTagName("TextEntry");
                for (int i = 0; i < entries.getLength(); i++) {
                    String value = ((IIOMetadataNode) entries.item(i)).getAttribute("value");
                    if (value.startsWith(HASH_PREFIX)) {
                        String hash = value.substring(HASH_PREFIX.length());
                        if (hash.matches("[0-9a-f]{64}")) return hash;
                    }
                }
            } finally { reader.dispose(); }
        } catch (IOException | RuntimeException ignored) {
            // Legacy images with unreadable metadata are still indexed by their actual bytes.
        }
        return null;
    }
}
