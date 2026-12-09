package de.iluzio.cashonaut;

import com.formdev.flatlaf.FlatLightLaf;
import java.awt.*;
import java.awt.event.InputEvent;
import java.awt.event.MouseEvent;
import java.nio.file.Path;
import java.util.*;
import java.util.List;
import java.util.concurrent.TimeUnit;
import javax.swing.*;
import javax.swing.table.TableColumn;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class TableWidthsTest {
    @Test void sharesHeaderResizesImmediatelyAndRestoresThemInANewProcess(@TempDir Path temp) throws Exception {
        for (String action : List.of("save", "read")) {
            var process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                    "-Djava.awt.headless=true", "-Djava.util.prefs.userRoot=" + temp, "-cp", System.getProperty("java.class.path"),
                    Probe.class.getName(), action, temp.toString()).redirectErrorStream(true).start();
            assertTrue(process.waitFor(20, TimeUnit.SECONDS));
            assertEquals(0, process.exitValue(), new String(process.getInputStream().readAllBytes()));
        }
    }

    public static class Probe extends PotFixture {
        public static void main(String[] args) throws Exception {
            FlatLightLaf.setup();
            SwingUtilities.invokeAndWait(() -> new Probe().check(args[0].equals("save"), Path.of(args[1])));
        }

        private void check(boolean save, Path dir) {
            var source = new LedgerPanel(empty, () -> {});
            var second = new LedgerPanel(pots, () -> {});
            var tabs = new JTabbedPane();
            tabs.addTab("Giro", source);
            tabs.addTab("Sparen", second);
            var view = source.history;
            new BookingColumnLayout(List.of("core:AMOUNT"), Set.of("core:CURRENCY")).apply(view);
            var archive = new Archive(List.of(login), List.of(pots));
            var importer = new ReceiptImportPanel(List.of(), archive, new WorkbookStore(dir.resolve("test.xlsx")),
                    ignored -> {}, () -> {}, () -> null, BookingColumnLayout.DEFAULT);
            JTable receipts = findTable(importer, ReceiptImportTable.class);
            JTable importHistory = findTable(importer, EntriesTable.class);
            var editor = new BookingColumnEditor(BookingColumnLayout.DEFAULT, EntriesTable.columnCatalog(archive));
            var scroll = (JScrollPane) ((BorderLayout) editor.getLayout()).getLayoutComponent(BorderLayout.CENTER);
            JTable editorTable = (JTable) scroll.getViewport().getView();
            var sidebar = new PotTable(pots, true);
            var settings = new PotTable(pots, false);

            sizeForLayout(view, view.getPreferredSize().width);
            sizeForLayout(receipts, receipts.getPreferredSize().width);
            sizeForLayout(editorTable, editorTable.getPreferredSize().width);
            sizeForLayout(sidebar, 275);
            sizeForLayout(settings, 400);
            if (save) {
                resize(view, "Betrag", 231);
                resize(receipts, "Gesamtbetrag", 177);
                resize(editorTable, "Sichtbar", 54);
                resize(sidebar, "Geldtopf", 160);
                resize(settings, "Geldtopf", 255);
                settings.showLedger(pots, false);
                sizeForLayout(settings, 400);
            }
            tabs.setSelectedIndex(1);
            sizeForLayout(second.history, second.history.getPreferredSize().width);
            assertWidth(view, "Betrag", 231);
            assertWidth(second.history, "Betrag", 231);
            assertWidth(importHistory, "Betrag", 231);
            assertWidth(receipts, "Gesamtbetrag", 177);
            assertWidth(editorTable, "Sichtbar", 54);
            assertWidth(sidebar, "Saldo", 115);
            assertWidth(settings, "Saldo", 145);

            // Automatic layout changes are local to the viewport.
            sizeForLayout(sidebar, 350);
            var reopened = new PotTable(pots, true);
            sizeForLayout(reopened, 275);
            assertWidth(reopened, "Saldo", 115);
        }

        private static JTable findTable(Container parent, Class<?> modelType) {
            for (var c : parent.getComponents()) {
                if (c instanceof JTable table && modelType.isInstance(table.getModel())) return table;
                if (c instanceof Container child) {
                    var found = findTable(child, modelType);
                    if (found != null) return found;
                }
            }
            return null;
        }

        private static void sizeForLayout(JTable table, int width) {
            table.setSize(width, 120);
            table.doLayout();
            table.getTableHeader().setSize(width, 24);
        }

        private static void resize(JTable table, String name, int width) {
            var header = table.getTableHeader();
            TableColumn column = table.getColumn(name);
            int i = table.convertColumnIndexToView(column.getModelIndex());
            Rectangle rect = header.getHeaderRect(i);
            int x = rect.x + rect.width - 1;
            int end = x + width - rect.width;
            header.dispatchEvent(new MouseEvent(header, MouseEvent.MOUSE_PRESSED, 1, InputEvent.BUTTON1_DOWN_MASK,
                    x, 8, x, 8, 1, false, MouseEvent.BUTTON1));
            assertSame(column, header.getResizingColumn());
            header.dispatchEvent(new MouseEvent(header, MouseEvent.MOUSE_DRAGGED, 2, InputEvent.BUTTON1_DOWN_MASK,
                    end, 8, end, 8, 0, false, MouseEvent.NOBUTTON));
            if (table.getAutoResizeMode() != JTable.AUTO_RESIZE_OFF) sizeForLayout(table, table.getWidth());
            header.dispatchEvent(new MouseEvent(header, MouseEvent.MOUSE_RELEASED, 3, 0,
                    end, 8, end, 8, 1, false, MouseEvent.BUTTON1));
            if (table.getAutoResizeMode() == JTable.AUTO_RESIZE_OFF) sizeForLayout(table, table.getPreferredSize().width);
            assertWidth(table, name, width);
        }

        private static void assertWidth(JTable table, String column, int expected) {
            assertEquals(expected, table.getColumn(column).getWidth(), column);
        }
    }
}
