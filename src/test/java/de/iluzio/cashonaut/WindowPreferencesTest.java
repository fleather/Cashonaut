package de.iluzio.cashonaut;

import java.awt.Dimension;
import java.awt.Frame;
import java.awt.Rectangle;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class WindowPreferencesTest {
    private static final Rectangle NORMAL = new Rectangle(-900, 80, 650, 400);

    @Test void maximizedAndIconifiedFramesKeepTheirNormalBounds() {
        var placement = new WindowPreferences.Placement(NORMAL, Frame.NORMAL);
        var maximized = placement.update(new Rectangle(-1200, 0, 1200, 900), Frame.MAXIMIZED_BOTH);
        var iconified = maximized.update(new Rectangle(), Frame.ICONIFIED | Frame.MAXIMIZED_BOTH);
        assertEquals(NORMAL, maximized.normal());
        assertEquals(NORMAL, iconified.normal());
        assertEquals(Frame.ICONIFIED | Frame.MAXIMIZED_BOTH, iconified.state());
        var resized = new Rectangle(12, 30, 600, 450);
        assertEquals(new WindowPreferences.Placement(resized, Frame.NORMAL), iconified.update(resized, Frame.NORMAL));
    }

    @Test void restoresOnOriginalMonitorAndFitsChangedDesktopAndDialogContent() {
        var primary = new Rectangle(0, 25, 1000, 700);
        var left = new Rectangle(-1200, 0, 1200, 900);
        var screens = List.of(primary, left);
        assertEquals(NORMAL, WindowPreferences.visibleBounds(NORMAL, new Dimension(), screens, primary));
        assertEquals(new Rectangle(0, 80, 650, 400),
                WindowPreferences.visibleBounds(NORMAL, new Dimension(), List.of(primary), primary));
        assertEquals(primary, WindowPreferences.visibleBounds(new Rectangle(20, 30, 3000, 1500),
                new Dimension(), screens, primary));
        assertEquals(new Rectangle(300, 225, 700, 500), WindowPreferences.visibleBounds(
                new Rectangle(890, 620, 250, 140), new Dimension(700, 500), screens, primary));
    }

    @Test void remembersDistinctWindowsAcrossProcessesAndIgnoresInvalidValues(@TempDir Path temp) throws Exception {
        for (String action : List.of("save", "read")) {
            var process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                    "-Djava.util.prefs.userRoot=" + temp, "-cp", System.getProperty("java.class.path"),
                    PreferencesProbe.class.getName(), action).redirectErrorStream(true).start();
            assertTrue(process.waitFor(15, TimeUnit.SECONDS));
            assertEquals(0, process.exitValue(), new String(process.getInputStream().readAllBytes()));
        }
    }

    public static class PreferencesProbe {
        public static void main(String[] args) {
            var prefs = ProgramSettings.node().node("windows");
            var main = new WindowPreferences.Placement(NORMAL, Frame.MAXIMIZED_BOTH);
            var dialog = new WindowPreferences.Placement(new Rectangle(30, 40, 500, 300), Frame.NORMAL);
            if ("save".equals(args[0])) {
                main.save(prefs, "main");
                dialog.save(prefs, "bank-settings");
                return;
            }
            assertEquals(main, WindowPreferences.Placement.load(prefs, "main"));
            assertEquals(dialog, WindowPreferences.Placement.load(prefs, "bank-settings"));
            assertNull(WindowPreferences.Placement.load(prefs, "new-window"));
            for (String invalid : List.of("corrupt", "a,0,100,100,0", "0,0,-1,100,0", "0,0,100,100,8")) {
                prefs.put("invalid", invalid);
                assertNull(WindowPreferences.Placement.load(prefs, "invalid"));
            }
        }
    }
}
