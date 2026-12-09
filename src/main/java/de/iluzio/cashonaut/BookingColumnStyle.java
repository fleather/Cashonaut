package de.iluzio.cashonaut;

import java.awt.Color;
import java.awt.Font;

record BookingColumnStyle(FontStyle font, boolean grayText, boolean shaded) {
    static final BookingColumnStyle DEFAULT = new BookingColumnStyle(FontStyle.DEFAULT, false, false);
    static final Color SHADE = new Color(0xEFEFEF);

    enum FontStyle {
        DEFAULT("Standard", -1), NORMAL("Normal", Font.PLAIN), BOLD("Fett", Font.BOLD), ITALIC("Kursiv", Font.ITALIC);

        private final String label;
        private final int style;
        FontStyle(String label, int style) { this.label = label; this.style = style; }
        Font apply(Font base) { return this == DEFAULT || base.getStyle() == style ? base : base.deriveFont(style); }
        @Override public String toString() { return label; }
    }

    Color foreground() { return grayText ? Color.GRAY : Color.BLACK; }
}
