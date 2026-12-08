package de.iluzio.cashonaut;

import java.awt.*;
import java.awt.event.*;
import java.util.ArrayList;
import java.util.List;
import java.util.prefs.Preferences;

final class WindowPreferences {
    record Placement(Rectangle normal, int state) {
        Placement update(Rectangle current, int extendedState) {
            return new Placement(extendedState == Frame.NORMAL ? current : normal, extendedState);
        }

        void save(Preferences prefs, String key) {
            prefs.put(key, normal.x + "," + normal.y + "," + normal.width + "," + normal.height + "," + state);
        }

        static Placement load(Preferences prefs, String key) {
            String[] fields = prefs.get(key, "").split(",", -1);
            if (fields.length != 5) return null;
            try {
                var bounds = new Rectangle(Integer.parseInt(fields[0]), Integer.parseInt(fields[1]),
                        Integer.parseInt(fields[2]), Integer.parseInt(fields[3]));
                int state = Integer.parseInt(fields[4]);
                if (bounds.isEmpty() || (state & ~(Frame.ICONIFIED | Frame.MAXIMIZED_BOTH)) != 0) return null;
                return new Placement(bounds, state);
            } catch (NumberFormatException ex) {
                return null;
            }
        }
    }

    static Rectangle visibleBounds(Rectangle saved, Dimension minimum, List<Rectangle> screens, Rectangle fallback) {
        Rectangle target = fallback;
        long largest = 0;
        for (var screen : screens) {
            var overlap = screen.intersection(saved);
            long area = overlap.isEmpty() ? 0 : (long) overlap.width * overlap.height;
            if (area > largest) {
                target = screen;
                largest = area;
            }
        }
        int width = Math.clamp(saved.width, Math.min(minimum.width, target.width), target.width);
        int height = Math.clamp(saved.height, Math.min(minimum.height, target.height), target.height);
        int x = Math.clamp(saved.x, target.x, target.x + target.width - width);
        int y = Math.clamp(saved.y, target.y, target.y + target.height - height);
        return new Rectangle(x, y, width, height);
    }

    private static Rectangle workArea(GraphicsConfiguration config) {
        var area = config.getBounds();
        var insets = Toolkit.getDefaultToolkit().getScreenInsets(config);
        return new Rectangle(area.x + insets.left, area.y + insets.top,
                area.width - insets.left - insets.right, area.height - insets.top - insets.bottom);
    }

    // Call after packing/positioning and before showing the window.
    static void track(Window window, String key) {
        var prefs = ProgramSettings.node().node("windows");
        var saved = Placement.load(prefs, key);
        if (saved != null) {
            var screens = new ArrayList<Rectangle>();
            for (var device : GraphicsEnvironment.getLocalGraphicsEnvironment().getScreenDevices())
                screens.add(workArea(device.getDefaultConfiguration()));
            var owner = window.getOwner();
            var fallback = workArea((owner == null ? window : owner).getGraphicsConfiguration());
            // Fixed-size messages may need more room for their current text.
            var minimum = window.isMinimumSizeSet() ? window.getMinimumSize() : new Dimension();
            if (window instanceof Dialog dialog && !dialog.isResizable()) minimum = window.getSize();
            Rectangle bounds = visibleBounds(saved.normal(), minimum, screens, fallback);
            window.setBounds(bounds);
            if (window instanceof Frame frame && saved.state() != Frame.NORMAL) {
                frame.setExtendedState(saved.state());
                if (frame.getExtendedState() != Frame.NORMAL) {
                    // Some window managers assign their own normal bounds when a frame opens maximized.
                    frame.addWindowStateListener(new WindowStateListener() {
                        @Override public void windowStateChanged(WindowEvent e) {
                            if (e.getNewState() != Frame.NORMAL) return;
                            frame.removeWindowStateListener(this);
                            EventQueue.invokeLater(() -> {
                                if (frame.isShowing() && frame.getExtendedState() == Frame.NORMAL)
                                    frame.setBounds(bounds);
                            });
                        }
                    });
                }
            }
        }

        class Tracker extends ComponentAdapter {
            Placement last = new Placement(window.getBounds(), Frame.NORMAL);

            void remember() {
                int state = window instanceof Frame frame ? frame.getExtendedState() : Frame.NORMAL;
                last = last.update(window.getBounds(), state);
                last.save(prefs, key);
            }

            @Override public void componentMoved(ComponentEvent e) { if (window.isShowing()) remember(); }
            @Override public void componentResized(ComponentEvent e) { if (window.isShowing()) remember(); }
        }
        var tracker = new Tracker();
        window.addComponentListener(tracker);
        window.addWindowStateListener(e -> tracker.remember());
        window.addWindowListener(new WindowAdapter() {
            @Override public void windowClosed(WindowEvent e) { tracker.remember(); }
        });
    }
}
