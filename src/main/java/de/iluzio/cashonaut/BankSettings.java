package de.iluzio.cashonaut;

import java.awt.*;
import java.util.*;
import java.util.List;
import javax.swing.*;
import net.miginfocom.swing.MigLayout;

final class BankSettings extends JPanel {
    record Decision(Login login, Archive draft, boolean discover) {}
    private final JTextField label, bank, user, customer, tanMedium;
    private final JComboBox<String> format = new JComboBox<>(new String[]{"camt", "MT940"});
    final JTabbedPane accounts = new JTabbedPane(JTabbedPane.TOP, JTabbedPane.SCROLL_TAB_LAYOUT);
    private Archive draft;
    private final UUID loginId;

    BankSettings(Archive archive, Login old) {
        super(new MigLayout("wrap 2,fill", "[][grow,fill]", "[][][][][][][grow,fill]"));
        draft = archive;
        loginId = old == null ? UUID.randomUUID() : old.id();
        label = field("Bezeichnung", old == null ? "" : old.label());
        bank = field("Bank (BLZ oder BIC)", old == null ? "" : old.bank());
        user = field("Benutzerkennung", old == null ? "" : old.user());
        customer = field("Kunden-ID (falls abweichend)", old == null ? "" : old.customer());
        tanMedium = field("TAN-Medium (optional)", old == null ? "" : old.tanMedium());
        tanMedium.setToolTipText("Bei der Bank hinterlegte Bezeichnung, z. B. „Alle Geräte“.");
        add(new JLabel("Umsatzformat"));
        add(format);
        format.setSelectedIndex(old == null || old.camt() ? 0 : 1);
        add(accounts, "span,grow");
        populate();
        if (old != null) lockIdentity();
    }

    private JTextField field(String title, String value) {
        add(new JLabel(title));
        var input = new JTextField(value, 28);
        add(input);
        return input;
    }

    private void lockIdentity() {
        bank.setEditable(false);
        user.setEditable(false);
        customer.setEditable(false);
    }

    private void populate() {
        accounts.removeAll();
        for (Ledger ledger : draft.ledgers()) {
            if (loginId.equals(ledger.login()))
                accounts.addTab(ledger.account().toString(), new AccountSettings(ledger));
        }
    }

    Decision ask(Component parent) {
        String discover = "Konten ermitteln …";
        boolean hasAccounts = accounts.getTabCount() > 0;
        String[] options = hasAccounts ? new String[]{"Speichern", discover, "Abbrechen"} :
                new String[]{discover, "Abbrechen"};
        while (true) {
            var pane = new JOptionPane(this, JOptionPane.PLAIN_MESSAGE, JOptionPane.DEFAULT_OPTION,
                    null, options, options[0]);
            Dialogs.show("bank-settings", parent, "Bankzugang und Konten", pane, true);
            int chosen = Arrays.asList(options).indexOf(pane.getValue());
            if (chosen < 0 || chosen == options.length - 1) return null;
            if (label.getText().isBlank() || bank.getText().isBlank() || user.getText().isBlank()) {
                Dialogs.message("bank-validation", parent, "Bitte Bezeichnung, Bank und Benutzerkennung ausfüllen.",
                        "Bankzugang", JOptionPane.INFORMATION_MESSAGE);
                continue;
            }
            var login = new Login(loginId, label.getText().strip(), bank.getText().strip(), user.getText().strip(),
                    customer.getText().isBlank() ? user.getText().strip() : customer.getText().strip(),
                    format.getSelectedIndex() == 0, tanMedium.getText());
            try {
                return new Decision(login, editedDraft(login), options[chosen].equals(discover));
            } catch (IllegalArgumentException ex) {
                Dialogs.message("bank-validation", parent, ex.getMessage(), "Bankzugang", JOptionPane.WARNING_MESSAGE);
            }
        }
    }

    Archive editedDraft(Login login) {
        var edited = draft.configure(login, List.of(), Set.of());
        for (int i = 0; i < accounts.getTabCount(); i++) {
            var tab = (AccountSettings) accounts.getComponentAt(i);
            try {
                edited = edited.replace(tab.result());
            } catch (IllegalArgumentException ex) {
                accounts.setSelectedIndex(i);
                throw ex;
            }
        }
        return edited;
    }

    void discovered(Decision decision, List<Account> offered) {
        Set<String> selected = new HashSet<>();
        for (Ledger ledger : decision.draft().ledgers())
            if (loginId.equals(ledger.login()) && ledger.managed()) selected.add(ledger.account().key());
        if (accounts.getTabCount() == 0 && offered.size() == 1) selected.add(offered.getFirst().key());
        draft = decision.draft().configure(decision.login(), offered, selected);
        lockIdentity();
        populate();
    }
}

class AccountSettings extends JPanel {
    private Ledger ledger;
    final JTextField accountName = new JTextField();
    final JTextField tabColor = new JTextField(8);
    final JCheckBox managed = new JCheckBox("Konto aktiv");
    final PotTable pots;
    private final JButton rename = new JButton("Umbenennen …"), archive = new JButton("Archivieren …");

    AccountSettings(Ledger ledger) {
        super(new MigLayout("wrap 3,fill", "[][][grow,left]", "[][][][grow,fill][]"));
        this.ledger = ledger;
        var nameLabel = new JLabel("Kontoname");
        nameLabel.setLabelFor(accountName);
        add(nameLabel);
        accountName.setText(ledger.account().label());
        accountName.setToolTipText("Leer lassen, um den Namen der Bank zu verwenden.");
        add(accountName, "span 2,growx");
        var colorLabel = new JLabel("Reiterfarbe");
        colorLabel.setLabelFor(tabColor);
        add(colorLabel);
        tabColor.setText(ledger.account().tabColor());
        tabColor.setToolTipText("Farbcode im Format #RRGGBB");
        add(tabColor);
        var chooseColor = new JButton("…");
        chooseColor.setToolTipText("Reiterfarbe auswählen");
        chooseColor.getAccessibleContext().setAccessibleName("Reiterfarbe auswählen");
        chooseColor.addActionListener(e -> new ColorPalette(tabColor).show(chooseColor, 0, chooseColor.getHeight()));
        add(chooseColor);
        managed.setSelected(ledger.managed());
        add(managed, "span");
        pots = new PotTable(ledger, false);
        add(new JScrollPane(pots), "span,grow");
        var create = new JButton("Anlegen …");
        add(create);
        add(rename);
        add(archive);
        pots.getSelectionModel().addListSelectionListener(e -> updateActions());
        updateActions();
        create.addActionListener(e -> {
            String name = askName(null);
            if (name != null) update(this.ledger.createPot(name));
        });
        rename.addActionListener(e -> {
            UUID id = pots.selectedId();
            String name = askName(this.ledger.pot(id).name());
            if (name != null) update(this.ledger.renamePot(id, name));
        });
        archive.addActionListener(e -> {
            UUID id = pots.selectedId();
            if (confirmArchive((String) pots.getValueAt(pots.getSelectedRow(), 0))) update(this.ledger.archivePot(id));
        });
    }

    String askName(String current) {
        return (String) Dialogs.input(current == null ? "pot-create" : "pot-rename", this, "Topfname",
                current == null ? "Geldtopf anlegen" : "Geldtopf umbenennen",
                JOptionPane.PLAIN_MESSAGE, null, current);
    }

    boolean confirmArchive(String name) {
        return Dialogs.confirm("pot-archive", this, "„" + name
                + "“ archivieren? Zugehörige Buchungen bleiben sichtbar und sind danach gesperrt.",
                "Geldtopf archivieren", JOptionPane.QUESTION_MESSAGE) == JOptionPane.OK_OPTION;
    }

    private void updateActions() {
        boolean selected = pots.getSelectedRow() >= 0;
        rename.setEnabled(selected);
        boolean zero = selected && ((java.math.BigDecimal) pots.getValueAt(pots.getSelectedRow(), 1)).signum() == 0;
        archive.setEnabled(zero);
        archive.setToolTipText("Ein Geldtopf lässt sich bei Saldo null archivieren.");
    }
    private void update(Ledger edited) {
        ledger = edited;
        pots.clearSelection();
        pots.showLedger(edited, false);
        updateActions();
    }
    Ledger result() { return ledger.editSettings(accountName.getText(), tabColor.getText(), managed.isSelected()); }
}
