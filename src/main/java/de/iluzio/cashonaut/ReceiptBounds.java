package de.iluzio.cashonaut;

import java.awt.Rectangle;

/** Coordinates in thousandths of the original raster, measured from its top left. */
record ReceiptBounds(int x, int y, int w, int h) {
    ReceiptBounds {
        if (x < 0 || y < 0 || w <= 0 || h <= 0 || x > 1000 - w || y > 1000 - h)
            throw new IllegalArgumentException("Ungültiger Belegrahmen.");
    }

    Rectangle pixels(int width, int height) {
        int left = (int) ((long) x * width / 1000);
        int top = (int) ((long) y * height / 1000);
        int right = (int) Math.ceilDiv((long) (x + w) * width, 1000);
        int bottom = (int) Math.ceilDiv((long) (y + h) * height, 1000);
        return new Rectangle(left, top, right - left, bottom - top);
    }
}
