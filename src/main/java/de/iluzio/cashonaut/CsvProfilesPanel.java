package de.iluzio.cashonaut;

import java.awt.*;
import java.util.List;
import java.util.Collections;
import javax.swing.*;

final class CsvProfilesPanel extends JPanel {
    private final DefaultListModel<CsvProfile> profiles = new DefaultListModel<>();
    private final JList<CsvProfile> list = new JList<>(profiles);

    CsvProfilesPanel(List<CsvProfile> initial) {
        super(new BorderLayout(6, 6));
        profiles.addAll(initial);
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        add(new JScrollPane(list));
        var buttons = new JPanel(new FlowLayout(FlowLayout.LEADING));
        var create = new JButton("Aus CSV anlegen …");
        var edit = new JButton("Bearbeiten …");
        var copy = new JButton("Duplizieren …");
        var remove = new JButton("Löschen");
        buttons.add(create);
        buttons.add(edit);
        buttons.add(copy);
        buttons.add(remove);
        add(buttons, BorderLayout.SOUTH);
        for (var button : List.of(edit, copy, remove)) {
            button.setEnabled(false);
            list.addListSelectionListener(e -> button.setEnabled(!list.isSelectionEmpty()));
        }
        create.addActionListener(e -> {
            var editor = new CsvProfileEditor(null);
            if (editor.choose(this, true)) edit(editor, -1);
        });
        edit.addActionListener(e -> edit(new CsvProfileEditor(list.getSelectedValue()), list.getSelectedIndex()));
        copy.addActionListener(e -> {
            var editor = new CsvProfileEditor(list.getSelectedValue());
            editor.name.setText(editor.name.getText() + " (Kopie)");
            edit(editor, -1);
        });
        remove.addActionListener(e -> profiles.remove(list.getSelectedIndex()));
    }

    private void edit(CsvProfileEditor editor, int index) {
        while (Dialogs.confirm("csv-profile", this, editor, "CSV-Importprofil", JOptionPane.PLAIN_MESSAGE)
                == JOptionPane.OK_OPTION) {
            try {
                CsvProfile result = editor.result();
                for (int i = 0; i < profiles.size(); i++)
                    Ledger.check(i == index || !profiles.get(i).name().equalsIgnoreCase(result.name()),
                            "Dieser Profilname ist bereits vergeben.");
                if (index < 0) profiles.addElement(result);
                else profiles.set(index, result);
                list.setSelectedValue(result, true);
                return;
            } catch (IllegalArgumentException ex) {
                Dialogs.message("csv-error", this, ex.getMessage(), "CSV-Importprofil", JOptionPane.WARNING_MESSAGE);
            }
        }
    }

    List<CsvProfile> result() { return List.copyOf(Collections.list(profiles.elements())); }
}
