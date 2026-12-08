package de.iluzio.cashonaut;

import com.formdev.flatlaf.util.UIScale;
import java.awt.*;
import javax.swing.*;

final class ColorPalette extends JPopupMenu {
    private static final String[] COLORS = {
            "#F44336", "#E91E63", "#9C27B0", "#673AB7", "#3F51B5",
            "#2196F3", "#03A9F4", "#00BCD4", "#009688", "#4CAF50",
            "#8BC34A", "#FF9800", "#FF5722", "#795548", "#607D8B"
    };

    ColorPalette(JTextField field) {
        setLayout(new GridLayout(3, 5));
        for (String code : COLORS) {
            var swatch = new Swatch(code);
            swatch.setSelected(code.equalsIgnoreCase(field.getText().strip()));
            swatch.addActionListener(e -> field.setText(code));
            add(swatch);
        }
    }

    private static final class Swatch extends JMenuItem {
        private final Color color;

        Swatch(String code) {
            color = Color.decode(code);
            setToolTipText(code);
            getAccessibleContext().setAccessibleName(code);
            setPreferredSize(UIScale.scale(new Dimension(40, 40)));
        }

        @Override protected void paintComponent(Graphics graphics) {
            var g = (Graphics2D) graphics.create();
            try {
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                int size = Math.min(getWidth(), getHeight());
                g.translate((getWidth() - size) / 2, (getHeight() - size) / 2);
                g.scale(size / 40.0, size / 40.0);
                if (isArmed()) {
                    g.setColor(getForeground());
                    g.drawOval(2, 2, 36, 36);
                }
                g.setColor(color);
                g.fillOval(5, 5, 30, 30);
                if (isSelected()) {
                    g.setColor(Color.WHITE);
                    g.setStroke(new BasicStroke(2, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                    g.drawPolyline(new int[]{12, 17, 28}, new int[]{20, 25, 14}, 3);
                }
            } finally {
                g.dispose();
            }
        }
    }
}
