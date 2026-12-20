package de.iluzio.cashonaut;

import java.awt.Component;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.prefs.*;
import javax.swing.*;
import net.miginfocom.swing.MigLayout;

record ProgramSettings(String key, String model, BookingColumnLayout columns, List<CsvProfile> profiles) {
    ProgramSettings(String key, String model, BookingColumnLayout columns) { this(key, model, columns, List.of()); }
    ProgramSettings(String key, String model) { this(key, model, BookingColumnLayout.DEFAULT); }
    static Preferences node() { return Preferences.userNodeForPackage(Homebanking.class); }

    static ProgramSettings load(Preferences prefs) {
        return new ProgramSettings(prefs.get("openai.key", ""), prefs.get("openai.model", "gpt-4o-mini"),
                BookingColumnLayout.load(prefs), profiles(prefs));
    }

    private static List<CsvProfile> profiles(Preferences prefs) {
        return List.of(PreferenceJson.load(prefs, "csvProfiles", CsvProfile[].class, new CsvProfile[0]));
    }

    void save(Preferences prefs) throws BackingStoreException {
        Ledger.check(key.length() <= Preferences.MAX_VALUE_LENGTH && model.length() <= Preferences.MAX_VALUE_LENGTH
                && key.indexOf(0) < 0 && model.indexOf(0) < 0, "API-Schlüssel oder Modellname ist ungültig.");
        prefs.put("openai.key", key);
        prefs.put("openai.model", model);
        columns.save(prefs);
        if (!profiles.equals(profiles(prefs))) PreferenceJson.save(prefs, "csvProfiles", "csv-", profiles);
        prefs.flush();
    }

    ProgramSettings edit(Component parent, Map<String,String> catalog) {
        var password = new JPasswordField(key, 28);
        var modelField = new JTextField(model, 28);
        var panel = new JPanel(new MigLayout("wrap 2", "[][grow,fill]"));
        panel.add(new JLabel("OpenAI-API-Schlüssel"));
        panel.add(password);
        panel.add(new JLabel("OpenAI-Modell"));
        panel.add(modelField);
        var editor = new BookingColumnEditor(columns, catalog);
        var tabs = new JTabbedPane();
        var csv = new CsvProfilesPanel(profiles);
        tabs.addTab("Buchungstabelle", editor);
        tabs.addTab("CSV-Importprofile", csv);
        tabs.addTab("Belegerkennung", panel);
        try {
            if (Dialogs.confirm("program-settings", parent, tabs, "Programmeinstellungen",
                    JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION) return null;
            char[] chars = password.getPassword();
            try { return new ProgramSettings(new String(chars).strip(), modelField.getText().strip(), editor.result(), csv.result()); }
            finally { Arrays.fill(chars, '\0'); }
        } finally { password.setText(""); }
    }

    @Override public String toString() { return "Programmeinstellungen"; }
}
