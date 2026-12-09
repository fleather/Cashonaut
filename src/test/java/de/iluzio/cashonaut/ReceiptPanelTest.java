package de.iluzio.cashonaut;

import java.awt.*;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.*;
import javax.swing.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class ReceiptPanelTest extends PotFixture {
    @TempDir Path dir;

    private static <T> T edt(Callable<T> action) throws Exception {
        var task = new FutureTask<>(action);
        SwingUtilities.invokeAndWait(task);
        return task.get();
    }

    private static void await(BooleanSupplier condition) throws Exception {
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
        while (!edt(condition::getAsBoolean)) {
            if (System.nanoTime() > until) fail("Swing-Aktion hat den erwarteten Zustand nicht erreicht.");
            Thread.sleep(15);
        }
    }

    private static <T> T find(Container root, Class<T> type, Predicate<T> filter) {
        for (Component child : root.getComponents()) {
            if (type.isInstance(child) && filter.test(type.cast(child))) return type.cast(child);
            if (child instanceof Container container) {
                T match = find(container, type, filter);
                if (match != null) return match;
            }
        }
        return null;
    }

    private static JButton button(Container panel, String text) {
        return Objects.requireNonNull(find(panel, JButton.class, b -> text.equals(b.getText())));
    }

    @Test void completeImportThroughSwingWithManualChoicePreviewSearchAndAllThreeDecisions() throws Exception {
        Entry one = entry("-42.85", "EUR", Status.BOOKED);
        Entry two = entry("-42.85", "EUR", Status.BOOKED);
        var other = new Account("two", "Zweites Konto", "DE2", Map.of());
        var archive = new Archive(List.of(login), List.of(pots.merge(fetch("100", one)),
                new Ledger(UUID.randomUUID(), login.id(), other, true, List.of(two))));
        var store = new WorkbookStore(dir.resolve("Konten.xlsx"));
        store.load();
        store.save(archive);
        var paths = List.of(ReceiptArchiveTest.image(dir.resolve("eins.png"), 1),
                ReceiptArchiveTest.image(dir.resolve("zwei.png"), 2), ReceiptArchiveTest.image(dir.resolve("drei.png"), 3));
        var accepted = new AtomicReference<Archive>();
        var closed = new AtomicBoolean();
        var panel = edt(() -> {
            var view = new ReceiptImportPanel(paths, archive, store, accepted::set, () -> closed.set(true),
                    () -> file -> file.source().equals(paths.getFirst())
                            ? ReceiptData.parse("Laden", DATE.toString(), "42,85", "EUR", new ReceiptBounds(100, 200, 400, 600)) : ReceiptData.EMPTY,
                    new BookingColumnLayout(List.of("core:AMOUNT"), Set.of("core:IBAN"),
                            Map.of("core:AMOUNT", new BookingColumnStyle(BookingColumnStyle.FontStyle.ITALIC, true, true))));
            view.start();
            return view;
        });
        await(() -> button(panel, "OK").isEnabled());
        await(() -> find(panel, JLabel.class, l -> l.getIcon() instanceof ImageIcon icon
                && icon.getIconWidth() == 4 && icon.getIconHeight() == 6) != null);
        edt(() -> {
            var table = find(panel, JTable.class, t -> t.getModel() instanceof ReceiptImportTable);
            var history = find(panel, JTable.class, t -> t.getModel() instanceof EntriesTable);
            table.setValueAt("Laden korrigiert", 0, 1);
            button(panel, "Erneut zuordnen").doClick();
            assertEquals(3, table.getRowCount());
            assertFalse(history.isCellEditable(0,0));
            assertEquals("Betrag", history.getColumnName(0));
            var accounts = find(panel, JComboBox.class, c -> c.getSelectedItem() instanceof Account);
            accounts.setSelectedIndex(1);
            assertEquals("Betrag", history.getColumnName(0));
            assertThrows(IllegalArgumentException.class, () -> history.getColumn("Gegen-IBAN"));
            var query = find(panel, JTextField.class, f -> f.isEditable());
            query.setText("keine solche Buchung");
            assertEquals(0, history.getRowCount());
            query.setText("händler");
            assertEquals(1, history.getRowCount());
            int amountColumn = history.getColumnModel().getColumnIndex("Betrag");
            var amount = (JLabel) history.prepareRenderer(history.getCellRenderer(0, amountColumn), 0, amountColumn);
            assertEquals(SwingConstants.RIGHT, amount.getHorizontalAlignment());
            assertEquals(Color.RED, amount.getForeground());
            assertEquals(Font.ITALIC, amount.getFont().getStyle());
            assertEquals(BookingColumnStyle.SHADE, amount.getBackground());
            int total = table.getColumnModel().getColumnIndex("Gesamtbetrag");
            assertTrue(table.prepareRenderer(table.getCellRenderer(0, total), 0, total).getFont().isBold());
            assertTrue(table.editCellAt(0, total));
            assertTrue(table.getEditorComponent().getFont().isBold());
            table.getCellEditor().cancelCellEditing();
            var candidates = find(panel, JComboBox.class, c -> c.getItemCount() == 3 && c.getItemAt(1) instanceof ReceiptMatch);
            assertEquals(0, candidates.getSelectedIndex());
            candidates.setSelectedIndex(2);
            assertEquals(two.id(), ((ReceiptMatch) candidates.getSelectedItem()).ref().entryId());
            candidates.setSelectedIndex(0);
            assertEquals("", table.getValueAt(0,5));
            candidates.setSelectedIndex(2);
            assertTrue(table.editCellAt(1,8));
            ((JComboBox<?>) table.getEditorComponent()).setSelectedItem(ImportChoice.ALONE);
            button(panel, "OK").doClick();
            return null;
        });
        await(() -> accepted.get() != null);
        assertEquals(accepted.get(), store.load());
        assertEquals("", accepted.get().ledgers().getFirst().entries().getFirst().receipt());
        String linked = accepted.get().ledgers().getLast().entries().getFirst().receipt();
        assertTrue(linked.endsWith("Laden_korrigiert.png"));
        var cropped = javax.imageio.ImageIO.read(store.receiptDirectory().resolve(linked).toFile());
        assertEquals(4, cropped.getWidth());
        assertEquals(6, cropped.getHeight());
        assertFalse(Files.exists(paths.getFirst()));
        assertFalse(Files.exists(paths.get(1)));
        assertTrue(Files.exists(paths.get(2)));
        edt(() -> { button(panel, "Schließen").doClick(); return null; });
        assertTrue(closed.get());
    }

    @Test void cancellingDuringRecognitionLeavesWorkbookArchiveAndSourcesUntouched() throws Exception {
        var store = new WorkbookStore(dir.resolve("Konten.xlsx"));
        var archive = new Archive(List.of(login), List.of(empty));
        store.load();
        store.save(archive);
        byte[] book = Files.readAllBytes(dir.resolve("Konten.xlsx"));
        Path source = ReceiptArchiveTest.image(dir.resolve("bleibt.png"), 12);
        byte[] before = Files.readAllBytes(source);
        var inRequest = new CountDownLatch(1);
        var interrupted = new CountDownLatch(1);
        var closed = new AtomicBoolean();
        var panel = edt(() -> {
            var view = new ReceiptImportPanel(List.of(source), archive, store, unused -> fail(),
                    () -> closed.set(true), () -> file -> {
                        inRequest.countDown();
                        try { new CountDownLatch(1).await(10, TimeUnit.SECONDS); }
                        catch (InterruptedException ex) { interrupted.countDown(); throw ex; }
                        return ReceiptData.EMPTY;
                    }, BookingColumnLayout.DEFAULT);
            view.start();
            return view;
        });
        assertTrue(inRequest.await(5, TimeUnit.SECONDS));
        edt(() -> { button(panel, "Abbrechen").doClick(); return null; });
        assertTrue(interrupted.await(5, TimeUnit.SECONDS));
        assertTrue(closed.get());
        assertArrayEquals(book, Files.readAllBytes(dir.resolve("Konten.xlsx")));
        assertArrayEquals(before, Files.readAllBytes(source));
        assertFalse(Files.exists(store.receiptDirectory()));
    }
}
