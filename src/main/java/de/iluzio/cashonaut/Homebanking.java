package de.iluzio.cashonaut;

import com.formdev.flatlaf.FlatLightLaf;
import java.awt.*;
import java.awt.event.*;
import java.nio.file.Path;
import java.nio.file.Files;
import java.util.*;
import java.util.List;
import java.util.concurrent.*;
import java.util.function.*;
import javax.swing.*;

public final class Homebanking {
    private final JFrame frame = new JFrame("Cashonaut");
    private final JButton configure = new JButton("Bankzugänge …");
    private final JButton all = new JButton("Alle abrufen");
    private final JButton importReceipts = new JButton("Belege importieren …");
    private final JButton settings = new JButton("Programmeinstellungen …");
    private final AccountTabs tabs = new AccountTabs();
    private final JLabel status = new JLabel();
    private final WorkbookStore store;
    private Archive archive;
    private BookingColumnLayout columnLayout = BookingColumnLayout.load(ProgramSettings.node());
    private boolean busy;

    public static void main(String[] args) {
        Path path = args.length == 0 ? Path.of(System.getProperty("user.home"), ".cashonaut", "Konten.xlsx")
                : Path.of(args[0]);
        FlatLightLaf.setup();
        WorkbookStore store = new WorkbookStore(path);
        JWindow splash = onEdt(Homebanking::showSplash);
        try {
            Archive archive = store.load();
            SwingUtilities.invokeLater(() -> {
                try {
                    new Homebanking(store, archive, path);
                } finally {
                    splash.dispose();
                }
            });
        } catch (Exception e) {
            SwingUtilities.invokeLater(() -> {
                splash.dispose();
                Dialogs.message("archive-error", null, path + "\n" + Refresh.message(e),
                        "Archiv konnte nicht geöffnet werden", JOptionPane.ERROR_MESSAGE);
            });
        }
    }

    private static JWindow showSplash() {
        var image = new ImageIcon(Homebanking.class.getResource("splash.png"));
        var window = new JWindow();
        window.add(new JLabel(image));
        window.pack();
        window.setLocationRelativeTo(null);
        window.setVisible(true);
        return window;
    }

    private Homebanking(WorkbookStore store, Archive archive, Path path) {
        this.store = store;
        this.archive = archive;
        var tools = new JPanel(new FlowLayout(FlowLayout.LEADING));
        tools.add(configure);
        tools.add(all);
        tools.add(importReceipts);
        tools.add(settings);
        importReceipts.addActionListener(e -> importReceipts());
        settings.addActionListener(e -> editProgramSettings());
        configure.addActionListener(e -> configure());
        all.addActionListener(e -> refresh(archiveIds()));
        frame.add(tools, BorderLayout.NORTH);
        frame.add(tabs);
        status.setBorder(BorderFactory.createEmptyBorder(6,10,6,10));
        frame.add(status, BorderLayout.SOUTH);
        frame.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        frame.addWindowListener(new WindowAdapter() {
            @Override public void windowClosing(WindowEvent e) {
                if (!busy) frame.dispose();
                else status.setText("Bitte den laufenden Vorgang abwarten.");
            }
        });
        rebuild();
        status.setText(tabs.getTabCount() == 0 ? "Über „Bankzugänge“ einen Zugang einrichten." : "Archiv: " + path);
        frame.setSize(1100, 650);
        frame.setLocationByPlatform(true);
        WindowPreferences.track(frame, "main");
        frame.setVisible(true);
    }

    private Set<UUID> archiveIds() {
        Set<UUID> ids = new HashSet<>();
        archive.ledgers().stream().filter(Ledger::managed).forEach(l -> ids.add(l.id()));
        return ids;
    }
    private void rebuild() {
        UUID active = tabs.getSelectedComponent() instanceof LedgerPanel p ? p.ledger.id() : null;
        tabs.removeAll();
        for (Ledger ledger : archive.ledgers()) {
            if (!ledger.managed()) continue;
            var panel = new LedgerPanel(ledger, () -> refresh(Set.of(ledger.id())), edited -> {
                if (busy || archive.ledgers().stream().noneMatch(current -> current == ledger)) return;
                Archive next = archive.replace(edited);
                run("Geldtöpfe werden gespeichert …", () -> {
                    store.save(next);
                    return next;
                }, updated -> accept(updated, "Geldtöpfe gespeichert."));
            }, this::openReceipt);
            panel.importCsv.addActionListener(e -> importCsv(ledger));
            columnLayout.apply(panel.history);
            tabs.addAccount(ledger.account(), panel);
            if (ledger.id().equals(active)) tabs.setSelectedComponent(panel);
        }
        setBusy(busy);
    }

    private void accept(Archive updated, String message) {
        archive = updated;
        rebuild();
        status.setText(message);
    }

    private void setBusy(boolean value) {
        busy = value;
        configure.setEnabled(!value);
        importReceipts.setEnabled(!value);
        settings.setEnabled(!value);
        all.setEnabled(!value && tabs.getTabCount() > 0);
        for (Component c : tabs.getComponents()) if (c instanceof LedgerPanel p) p.setBusy(value);
    }

    private void importCsv(Ledger ledger) {
        if (busy) return;
        var profiles = ProgramSettings.load(ProgramSettings.node()).profiles();
        if (profiles.isEmpty()) {
            Dialogs.message("csv-profiles", frame, "Bitte unter Programmeinstellungen → CSV-Importprofile ein Profil anlegen.",
                    "CSV importieren", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        var chooser = new JFileChooser();
        chooser.setDialogTitle("Umsätze für " + ledger.account() + " auswählen");
        chooser.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter("CSV-Dateien", "csv", "tsv", "txt"));
        if (chooser.showOpenDialog(frame) != JFileChooser.APPROVE_OPTION) return;
        Path file = chooser.getSelectedFile().toPath();
        run("CSV-Datei wird geprüft …", () -> {
            byte[] bytes = Files.readAllBytes(file);
            var suggested = profiles.stream().filter(p -> CsvImport.fits(bytes, p)).findFirst().orElse(profiles.getFirst());
            var profile = onEdt(() -> (CsvProfile) Dialogs.input("csv-profile-choice", frame,
                    "Importprofil für " + file.getFileName(), "CSV importieren – " + ledger.account(),
                    JOptionPane.QUESTION_MESSAGE, profiles.toArray(), suggested));
            if (profile == null) return archive;
            var rows = CsvImport.read(bytes, profile, ledger);
            var selected = onEdt(() -> CsvImportPanel.confirm(frame, ledger, profile, rows));
            if (selected.isEmpty()) return archive;
            var updated = archive.replace(CsvImport.append(ledger, rows, selected, profile.order()));
            store.backupBeforeRefresh();
            store.save(updated);
            return updated;
        }, updated -> {
            if (updated == archive) status.setText("Keine Buchungen importiert.");
            else {
                var changed = updated.ledgers().stream().filter(l -> l.id().equals(ledger.id())).findFirst().orElseThrow();
                accept(updated, (changed.entries().size() - ledger.entries().size()) + " Buchungen importiert.");
            }
        });
    }

    private void importReceipts() {
        if (busy) return;
        var chooser = new JFileChooser() {
            @Override protected JDialog createDialog(Component parent) {
                var dialog = super.createDialog(parent);
                WindowPreferences.track(dialog, "receipt-files");
                return dialog;
            }
        };
        chooser.setDialogTitle("Belegbilder auswählen");
        chooser.setMultiSelectionEnabled(true);
        chooser.setAcceptAllFileFilterUsed(false);
        chooser.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter("Belegbilder (JPEG, PNG)", "jpg", "jpeg", "png"));
        if (chooser.showOpenDialog(frame) != JFileChooser.APPROVE_OPTION) return;
        var paths = Arrays.stream(chooser.getSelectedFiles()).map(file -> file.toPath().toAbsolutePath().normalize()).toList();
        if (paths.isEmpty()) return;
        setBusy(true);
        try {
            ReceiptImportPanel.showDialog(frame, paths, archive, store, columnLayout,
                    updated -> accept(updated, "Belegimport beendet."));
        } finally { setBusy(false); }
    }

    private void editProgramSettings() {
        run("Programmeinstellungen öffnen …", () -> {
            var prefs = ProgramSettings.node();
            var current = ProgramSettings.load(prefs);
            var catalog = EntriesTable.columnCatalog(archive);
            var edited = onEdt(() -> current.edit(frame, catalog));
            if (edited != null) edited.save(prefs);
            return edited;
        }, edited -> {
            if (edited != null && !columnLayout.equals(edited.columns())) {
                columnLayout = edited.columns();
                rebuild();
            }
            status.setText(edited != null ? "Programmeinstellungen gespeichert." : "Bereit.");
        });
    }

    private void openReceipt(String filename) {
        run("Beleg wird geöffnet …", () -> {
            Path path = new ReceiptArchive(store.receiptDirectory()).resolve(filename);
            if (!Desktop.isDesktopSupported() || !Desktop.getDesktop().isSupported(Desktop.Action.OPEN))
                throw new java.io.IOException("Kein Standardbildbetrachter verfügbar. Belegdatei: " + path);
            Desktop.getDesktop().open(path.toFile());
            return path;
        }, path -> status.setText("Beleg geöffnet: " + path.getFileName()));
    }

    private void configure() {
        Object[] options = new Object[archive.logins().size()+1];
        options[0] = "Neuer Zugang";
        for (int i = 0; i < archive.logins().size(); i++) options[i+1] = archive.logins().get(i);
        Object option = options.length == 1 ? options[0] : Dialogs.input("bank-logins", frame,
                "Zugang auswählen oder hinzufügen", "Bankzugänge", JOptionPane.PLAIN_MESSAGE, options, options[0]);
        if (option == null) return;
        Login old = option instanceof Login login ? login : null;
        var settings = new BankSettings(archive, old);
        run("Bankzugang bearbeiten …", () -> {
            while (true) {
                var decision = onEdt(() -> settings.ask(frame));
                if (decision == null) throw new CancellationException();
                if (!decision.discover()) {
                    store.save(decision.draft());
                    return decision.draft();
                }
                try (Bank client = open(decision.login(), pin(decision.login()), this::tan, this::method)) {
                    List<Account> offered = client.accounts();
                    if (offered.isEmpty()) throw new IllegalStateException("Der Zugang liefert keine Konten.");
                    onEdt(() -> { settings.discovered(decision, offered); return null; });
                } catch (RuntimeException e) {
                    if (!Refresh.cancelled(e)) onEdt(() -> {
                        Dialogs.message("account-discovery-error", frame, Refresh.message(e), "Konten konnten nicht ermittelt werden",
                                JOptionPane.ERROR_MESSAGE);
                        return null;
                    });
                }
            }
        }, updated -> accept(updated, "Bankzugang und Geldtöpfe gespeichert."));
    }

    private Bank open(Login login, String pin, Function<String,String> tan, Function<Map<String,String>,String> method) {
        return new EasyFinBank(login, pin, tan, method, names -> onEdt(() -> {
            String hint = "\nUnter „Bankzugang und Konten“ kannst du die Bezeichnung im Feld „TAN-Medium“ hinterlegen.";
            if (names.isEmpty()) return (String) Dialogs.input("tan-medium", frame,
                    "Bitte die bei der Bank hinterlegte Bezeichnung des TAN-Mediums eingeben.\nBei Sparkassen-pushTAN kann das eine Zustellgruppe sein, z. B. „Alle Geräte“." + hint,
                    "TAN-Medium für " + login.label(), JOptionPane.QUESTION_MESSAGE, null, null);
            return (String) Dialogs.input("tan-medium", frame, "Welches TAN-Medium möchtest du verwenden?" + hint,
                    "TAN-Medium für " + login.label(), JOptionPane.QUESTION_MESSAGE,
                    names.toArray(), names.getFirst());
        }));
    }
    private void refresh(Set<UUID> ids) {
        run("Archiv wird vor dem Abruf gesichert …", () ->
                Refresh.runAndSave(store, archive, ids, this::open, this::pin, this::tan, this::method,
                        text -> SwingUtilities.invokeLater(() -> status.setText(text)),
                        (ledger, fetch) -> ledger.merge(fetch, (csv, bank) ->
                                onEdt(() -> CsvImportPanel.sameBooking(frame, ledger.account(), csv, bank)))), result -> {
            archive = result.archive();
            rebuild();
            status.setText(result.completed() + " Konto/Konten aktualisiert.");
            if (!result.errors().isEmpty()) Dialogs.message("refresh-notices", frame, String.join("\n", result.errors()),
                    "Abrufhinweise", JOptionPane.WARNING_MESSAGE);
        });
    }

    private String pin(Login l) { return onEdt(() -> secret("Banking-PIN für " + l.label())); }
    private String tan(String text) { return onEdt(() -> secret(text)); }
    private String secret(String prompt) {
        var input = new JPasswordField(22);
        int choice = Dialogs.confirm("bank-authentication", frame, new Object[]{prompt, input}, "Bankauthentifizierung",
                JOptionPane.PLAIN_MESSAGE);
        char[] chars = input.getPassword();
        input.setText("");
        try {
            if (choice != JOptionPane.OK_OPTION || chars.length == 0) throw new CancellationException();
            return new String(chars);
        } finally { Arrays.fill(chars, '\0'); }
    }
    private String method(Map<String,String> methods) {
        if (methods.size() == 1) return methods.keySet().iterator().next();
        return onEdt(() -> {
            var labels = new LinkedHashMap<String,String>();
            methods.forEach((code,label) -> labels.put(code + " – " + label, code));
            Object choice = Dialogs.input("tan-method", frame, "TAN-Verfahren auswählen", "Bankauthentifizierung",
                    JOptionPane.QUESTION_MESSAGE, labels.keySet().toArray(), labels.keySet().iterator().next());
            if (choice == null) throw new CancellationException();
            return labels.get(choice);
        });
    }
    private static <T> T onEdt(Callable<T> action) {
        var task = new FutureTask<>(action);
        SwingUtilities.invokeLater(task);
        try { return task.get(); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new CancellationException(); }
        catch (ExecutionException e) { throw new IllegalStateException(Refresh.message(e.getCause()), e.getCause()); }
    }

    private <T> void run(String message, Callable<T> action, Consumer<T> done) {
        if (busy) return;
        setBusy(true);
        status.setText(message);
        new SwingWorker<T,Void>() {
            @Override protected T doInBackground() throws Exception { return action.call(); }
            @Override protected void done() {
                try { done.accept(get()); }
                catch (Exception e) {
                    Throwable cause = e instanceof ExecutionException ? e.getCause() : e;
                    status.setText(Refresh.message(cause).lines().findFirst().orElse("Vorgang fehlgeschlagen"));
                    if (!Refresh.cancelled(cause)) Dialogs.message("operation-error", frame, Refresh.message(cause),
                            "Vorgang fehlgeschlagen", JOptionPane.ERROR_MESSAGE);
                } finally { setBusy(false); }
            }
        }.execute();
    }
}
