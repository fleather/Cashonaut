package de.iluzio.cashonaut;

import java.awt.*;
import java.util.*;
import java.util.List;
import java.util.concurrent.atomic.*;
import javax.swing.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PotUiTest extends PotFixture {
    private static JButton button(Container panel, String text) {
        return Arrays.stream(panel.getComponents()).filter(JButton.class::isInstance).map(JButton.class::cast)
                .filter(b -> text.equals(b.getText())).findFirst().orElseThrow();
    }
    private static JSplitPane split(LedgerPanel panel) {
        return Arrays.stream(panel.getComponents()).filter(JSplitPane.class::isInstance)
                .map(JSplitPane.class::cast).findFirst().orElse(null);
    }
    @Test void settingsManagePotsOfflineWithIdStableAcrossRenameAndConfirmedArchive() throws Exception {
        var names = new ArrayDeque<>(List.of("Ungebunden", "", "Ungebunden", "Ungebunden"));
        var confirmed = new AtomicBoolean(false);
        SwingUtilities.invokeAndWait(() -> {
            var settings = new AccountSettings(empty) {
                @Override String askName(String current) { return names.remove(); }
                @Override boolean confirmArchive(String name) { return confirmed.get(); }
            };
            var create = button(settings, "Anlegen …");
            var rename = button(settings, "Umbenennen …");
            var archive = button(settings, "Archivieren …");
            create.doClick();
            UUID id = settings.result().pots().getFirst().id();
            settings.pots.setRowSelectionInterval(0, 0);
            rename.doClick();
            assertEquals("", settings.result().pot(id).name());
            settings.pots.setRowSelectionInterval(0, 0);
            rename.doClick();
            create.doClick();
            assertNotEquals(settings.pots.getValueAt(0,0), settings.pots.getValueAt(1,0));
            settings.pots.setRowSelectionInterval(0, 0);
            archive.doClick();
            assertFalse(settings.result().pot(id).archived());
            confirmed.set(true);
            archive.doClick();
            assertEquals(1, settings.pots.getRowCount());
            assertTrue(settings.result().pot(id).archived());
            settings.managed.doClick();
            assertFalse(settings.result().managed());
            assertEquals(2, settings.result().pots().size());
        });
    }

    @Test void settingsOpenStoredAndPreviouslyDeselectedAccountsAsTabs() throws Exception {
        var other = new Account("two", "Zwei", "", Map.of());
        var draft = new Archive(List.of(login), List.of(pots)).configure(login, List.of(account, other), Set.of("key"));
        SwingUtilities.invokeAndWait(() -> {
            var settings = new BankSettings(draft, login);
            assertEquals(2, settings.accounts.getTabCount());
            settings.accounts.setSize(60, 200);
            settings.accounts.doLayout();
            assertEquals(JTabbedPane.SCROLL_TAB_LAYOUT, settings.accounts.getTabLayoutPolicy());
            assertEquals(1, settings.accounts.getTabRunCount());
            var first = (AccountSettings) settings.accounts.getComponentAt(0);
            assertEquals(pots, first.result());
            var second = (AccountSettings) settings.accounts.getComponentAt(1);
            assertFalse(second.managed.isSelected());
            assertEquals(0, second.pots.getRowCount());
            second.managed.doClick();
            assertEquals(List.of(first.result(), second.result()), settings.editedDraft(login).ledgers());
        });
    }

    @Test void accountNameEditedInDialogSurvivesRediscoveryBeforeSaving() throws Exception {
        var original = new Archive(List.of(login), List.of(pots));
        var updated = new Account(account.key(), "Giro Plus", account.iban(), Map.of("Filiale", "Mitte"));
        var added = new Account("two", "Tagesgeld", "DE2", Map.of());
        SwingUtilities.invokeAndWait(() -> {
            var settings = new BankSettings(original, login);
            var tab = (AccountSettings) settings.accounts.getComponentAt(0);
            assertEquals(account.bankName(), tab.accountName.getText());
            tab.accountName.setText(" Haushaltskonto ");
            tab.tabColor.setText("#856a40");
            var decision = new BankSettings.Decision(login, settings.editedDraft(login), true);
            settings.discovered(decision, List.of(added, updated));

            var reopened = (AccountSettings) settings.accounts.getComponentAt(0);
            assertEquals("Haushaltskonto", reopened.accountName.getText());
            assertEquals("#856A40", reopened.tabColor.getText());
            assertEquals("Haushaltskonto  DE1", settings.accounts.getTitleAt(0));
            assertEquals("Mitte", reopened.result().account().details().get("Filiale"));
            assertEquals(pots.id(), reopened.result().id());
            assertEquals(pots.pots(), reopened.result().pots());
            assertEquals(added.bankName(), ((AccountSettings) settings.accounts.getComponentAt(1)).accountName.getText());
            reopened.accountName.setText("");
            assertEquals(updated.bankName(), settings.editedDraft(login).ledgers().getFirst().account().label());
            assertEquals(account, original.ledgers().getFirst().account());
        });
    }

    @Test void paletteSetsOnlyTheFieldAndInvalidManualInputSelectsTheAffectedAccount() throws Exception {
        var other = new Account("two", "Zwei", "", Map.of());
        var draft = Archive.empty().configure(login, List.of(account, other), Set.of("key"));
        SwingUtilities.invokeAndWait(() -> {
            var settings = new BankSettings(draft, login);
            var tab = (AccountSettings) settings.accounts.getComponentAt(1);
            var palette = new ColorPalette(tab.tabColor);
            assertEquals(15, palette.getComponentCount());
            assertTrue(((JMenuItem) palette.getComponent(4)).isSelected());
            ((JMenuItem) palette.getComponent(9)).doClick();
            assertEquals("#4CAF50", tab.tabColor.getText());
            assertEquals(Account.DEFAULT_TAB_COLOR, draft.ledgers().getLast().account().tabColor());
            assertEquals("#4CAF50", settings.editedDraft(login).ledgers().getLast().account().tabColor());
            for (String invalid : List.of("", "123456", "#abc", "#12345678", "#12345g")) {
                tab.tabColor.setText(invalid);
                assertThrows(IllegalArgumentException.class, () -> settings.editedDraft(login));
                assertEquals(1, settings.accounts.getSelectedIndex());
            }
        });
    }

    @Test void contextMenuAssignsDuplicateNamesByIdAndBusyStateDisablesLocalActions() throws Exception {
        Entry entry = entry("25", "EUR", Status.BOOKED);
        Ledger ready = pots.renamePot(car, "Urlaub").merge(fetch("5", entry));
        var committed = new AtomicReference<Ledger>();
        SwingUtilities.invokeAndWait(() -> {
            var panel = new LedgerPanel(ready, () -> {}, committed::set);
            var menu = (JMenu) panel.menuFor(0).getComponent(0);
            assertEquals(3, menu.getItemCount());
            assertNotEquals(menu.getItem(1).getText(), menu.getItem(2).getText());
            menu.getItem(2).doClick();
            assertEquals(car, committed.get().assignments().get(entry.id()));
            panel.setBusy(true);
            assertFalse(panel.transfer.isEnabled());
            assertFalse(panel.fetch.isEnabled());
            assertEquals(0, panel.menuFor(0).getComponentCount());
            committed.set(null);
            menu.getItem(1).doClick();
            assertNull(committed.get());
            panel.setBusy(false);
            assertTrue(panel.transfer.isEnabled());
        });
    }

    @Test void mixedHistoryShowsTransferSeparatelyAndSidebarUsesTheBookedBalance() throws Exception {
        Entry booked = entry("-20", "EUR", Status.BOOKED), pending = entry("-25", "EUR", Status.PENDING);
        Ledger ready = pots.merge(fetch("100", booked, pending)).assign(booked.id(), holiday)
                .addTransfer(transfer(Pot.FREE, car, "200"));
        SwingUtilities.invokeAndWait(() -> {
            var panel = new LedgerPanel(ready, () -> {}, update -> {});
            var split = split(panel);
            assertNotNull(split);
            assertEquals(JSplitPane.HORIZONTAL_SPLIT, split.getOrientation());
            var sidebar = (JTable) ((JScrollPane) split.getRightComponent()).getViewport().getView();
            assertEquals(3, sidebar.getRowCount());
            assertEquals("Ungebunden", sidebar.getValueAt(0,0));
            var amount = (JLabel) sidebar.prepareRenderer(sidebar.getCellRenderer(0,1), 0,1);
            assertEquals(SwingConstants.RIGHT, amount.getHorizontalAlignment());
            assertEquals("-80,00 EUR", amount.getText());
            assertTrue(amount.getFont().isBold());
            assertNotEquals(sidebar.getForeground(), amount.getForeground());
            JTable history = panel.history;
            assertEquals(3, history.getRowCount());
            assertEquals(0, panel.menuFor(1).getComponentCount());
            assertNull(history.getValueAt(2, history.getColumn("Betrag").getModelIndex()));
            assertEquals("200,00 EUR", history.getValueAt(2, history.getColumn("Topfbetrag").getModelIndex()));
            int type = history.getColumn("Vorgang").getModelIndex();
            assertEquals("Umschichtung", history.getValueAt(2, type));
            assertNotNull(((JLabel) history.prepareRenderer(history.getCellRenderer(2,type), 2,type)).getIcon());
            assertNull(((JLabel) history.prepareRenderer(history.getCellRenderer(0,type), 0,type)).getIcon());
            assertEquals(2, panel.menuFor(2).getComponentCount());
            assertEquals("Ungebunden → Auto", history.getValueAt(2, history.getColumn("Topf").getModelIndex()));
        });
    }

    @Test void transferFormSupportsBackdatingEditingAndValidatesInput() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var names = new PotNames(pots);
            var form = new TransferForm(pots, names, null);
            form.date.setText("2020-02-29");
            form.amount.setText("12,34");
            form.purpose.setText("Rücklage");
            Transfer transfer = form.value();
            Ledger changed = pots.addTransfer(transfer);
            assertEquals(holiday, transfer.target());
            assertEquals("Rücklage", transfer.purpose());
            amount("12.34", changed, holiday);
            var edit = new TransferForm(changed, names, transfer);
            edit.amount.setText("3.45");
            edit.target.setSelectedItem(names.get(car));
            var edited = edit.value();
            assertEquals(transfer.id(), edited.id());
            assertEquals(java.time.LocalDate.of(2020,2,29), edited.booking());
            amount("3.45", changed.editTransfer(edited), car);
            edit.source.setSelectedItem(names.get(car));
            assertThrows(IllegalArgumentException.class, edit::value);
            edit.amount.setText("-2");
            assertThrows(IllegalArgumentException.class, edit::value);
        });
    }

    @Test void noSidebarForLegacyOrFullyArchivedLedgerButHistoricNamesRemainVisible() throws Exception {
        Entry income = entry("10", "EUR", Status.BOOKED);
        Ledger archived = pots.merge(fetch("50", income)).assign(income.id(), holiday)
                .addTransfer(transfer(holiday, Pot.FREE, "10")).archivePot(holiday).archivePot(car);
        SwingUtilities.invokeAndWait(() -> {
            var legacy = new LedgerPanel(empty, () -> {}, update -> {});
            assertNull(split(legacy));
            assertNull(legacy.transfer.getParent());
            assertThrows(IllegalArgumentException.class, () -> legacy.history.getColumn("Topf"));
            var panel = new LedgerPanel(archived, () -> {}, update -> {});
            assertNull(split(panel));
            int pot = panel.history.getColumn("Topf").getModelIndex();
            assertTrue(panel.history.getValueAt(0,pot).toString().contains("Urlaub"));
            assertTrue(panel.history.getValueAt(1,pot).toString().contains("archiviert"));
            assertEquals(0, panel.menuFor(0).getComponentCount());
            assertEquals(0, panel.menuFor(1).getComponentCount());
        });
    }
}
