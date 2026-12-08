package de.iluzio.cashonaut;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;
import javax.swing.*;
import net.miginfocom.swing.MigLayout;

final class TransferForm extends JPanel {
    private final PotNames names;
    private final Ledger ledger;
    private final UUID id;
    final JComboBox<PotChoice> source, target;
    final JTextField amount, date, purpose;

    TransferForm(Ledger ledger, PotNames names, Transfer old) {
        super(new MigLayout("wrap 2", "[][grow,fill]"));
        this.ledger = ledger;
        this.names = names;
        this.id = old == null ? UUID.randomUUID() : old.id();
        source = selector(old == null ? Pot.FREE : old.source());
        target = selector(old == null ? names.active().get(1).id() : old.target());
        amount = new JTextField(old == null ? "" : old.amount().toPlainString().replace('.', ','), 18);
        date = new JTextField((old == null ? LocalDate.now() : old.booking()).toString());
        purpose = new JTextField(old == null ? "" : old.purpose());
        add(new JLabel("Quelle")); add(source);
        add(new JLabel("Ziel")); add(target);
        add(new JLabel("Betrag (" + ledger.currency() + ")")); add(amount);
        add(new JLabel("Datum (JJJJ-MM-TT)")); add(date);
        add(new JLabel("Verwendungszweck")); add(purpose);
    }

    private JComboBox<PotChoice> selector(UUID selected) {
        var choices = new JComboBox<>(names.active().toArray(PotChoice[]::new));
        var renderer = new DefaultListCellRenderer();
        renderer.putClientProperty("html.disable", true);
        choices.setRenderer(renderer);
        choices.setSelectedItem(names.get(selected));
        return choices;
    }

    Transfer value() {
        String number = amount.getText().strip();
        Ledger.check(number.matches("[+]?[0-9]+([.,][0-9]+)?"),
                "Bitte einen positiven Betrag ohne Tausendertrennzeichen eingeben.");
        return new Transfer(id, LocalDate.parse(date.getText().strip()),
                ((PotChoice) source.getSelectedItem()).id(), ((PotChoice) target.getSelectedItem()).id(),
                new BigDecimal(number.replace(',', '.')), ledger.currency(), purpose.getText());
    }
}
