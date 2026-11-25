package de.homebanking;

import com.formdev.flatlaf.FlatLightLaf;
import java.awt.*;
import java.awt.event.*;
import java.nio.file.Path;
import java.util.*;
import java.util.List;
import java.util.concurrent.*;
import java.util.function.*;
import javax.swing.*;
import net.miginfocom.swing.MigLayout;

public final class Homebanking {
    private final JFrame frame = new JFrame("Homebanking");
    private final JButton configure = new JButton("Bankzugänge …");
    private final JButton all = new JButton("Alle abrufen");
    private final JTabbedPane tabs = new JTabbedPane();
    private final JLabel status = new JLabel();
    private final WorkbookStore store;
    private Archive archive;
    private boolean busy;

    public static void main(String[] args) {
        Path path = args.length == 0 ? Path.of(System.getProperty("user.home"), ".homebanking", "Konten.xlsx")
                : Path.of(args[0]);
        FlatLightLaf.setup();
        WorkbookStore store = new WorkbookStore(path);
        try {
            Archive archive = store.load();
            SwingUtilities.invokeLater(() -> new Homebanking(store, archive, path));
        } catch (Exception e) {
            SwingUtilities.invokeLater(() -> JOptionPane.showMessageDialog(null, path + "\n" + Refresh.message(e),
                    "Archiv konnte nicht geöffnet werden", JOptionPane.ERROR_MESSAGE));
        }
    }

    private Homebanking(WorkbookStore store, Archive archive, Path path) {
        this.store = store;
        this.archive = archive;
        var tools = new JPanel(new FlowLayout(FlowLayout.LEADING));
        tools.add(configure);
        tools.add(all);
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
            var panel = new LedgerPanel(ledger, () -> refresh(Set.of(ledger.id())));
            tabs.addTab(ledger.account().label(), panel);
            if (ledger.id().equals(active)) tabs.setSelectedComponent(panel);
        }
        setBusy(false);
    }
    private void setBusy(boolean value) {
        busy = value;
        configure.setEnabled(!value);
        all.setEnabled(!value && tabs.getTabCount() > 0);
        for (Component c : tabs.getComponents()) if (c instanceof LedgerPanel p) p.fetch.setEnabled(!value);
    }

    private void configure() {
        Object[] options = new Object[archive.logins().size()+1];
        options[0] = "Neuer Zugang";
        for (int i = 0; i < archive.logins().size(); i++) options[i+1] = archive.logins().get(i);
        Object option = options.length == 1 ? options[0] : JOptionPane.showInputDialog(frame,
                "Zugang auswählen oder hinzufügen", "Bankzugänge", JOptionPane.PLAIN_MESSAGE, null, options, options[0]);
        if (option == null) return;
        Login old = option instanceof Login login ? login : null;
        JPanel form = new JPanel(new MigLayout("wrap 2", "[][grow,fill]"));
        JTextField label = field(form, "Bezeichnung", old == null ? "" : old.label());
        JTextField bank = field(form, "Bank (BLZ oder BIC)", old == null ? "" : old.bank());
        JTextField user = field(form, "Benutzerkennung", old == null ? "" : old.user());
        JTextField customer = field(form, "Kunden-ID (falls abweichend)", old == null ? "" : old.customer());
        var format = new JComboBox<>(new String[]{"camt", "MT940"});
        format.setSelectedIndex(old == null || old.camt() ? 0 : 1);
        form.add(new JLabel("Umsatzformat"));
        form.add(format);
        // Bank and user identify the source of an existing archive.
        if (old != null) { bank.setEditable(false); user.setEditable(false); customer.setEditable(false); }
        while (JOptionPane.showConfirmDialog(frame, form, "Bankzugang einrichten", JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.PLAIN_MESSAGE) == JOptionPane.OK_OPTION) {
            if (label.getText().isBlank() || bank.getText().isBlank() || user.getText().isBlank()) {
                JOptionPane.showMessageDialog(frame, "Bitte Bezeichnung, Bank und Benutzerkennung ausfüllen.");
                continue;
            }
            Login login = new Login(old == null ? UUID.randomUUID() : old.id(), label.getText().strip(),
                    bank.getText().strip(), user.getText().strip(), customer.getText().isBlank() ?
                    user.getText().strip() : customer.getText().strip(), format.getSelectedIndex() == 0);
            run("Konten werden ermittelt …", () -> {
                List<Account> offered;
                try (Bank client = open(login, pin(login), this::tan, this::method)) { offered = client.accounts(); }
                if (offered.isEmpty()) throw new IllegalStateException("Der Zugang liefert keine Konten.");
                var selected = onEdt(() -> selectAccounts(login, offered));
                var updated = archive.configure(login, offered, selected);
                store.save(updated);
                return updated;
            }, updated -> { archive = updated; rebuild(); status.setText("Bankzugang gespeichert."); });
            return;
        }
    }

    private static JTextField field(JPanel panel, String name, String value) {
        panel.add(new JLabel(name));
        var field = new JTextField(value, 25);
        panel.add(field);
        return field;
    }
    private Set<String> selectAccounts(Login login, List<Account> offered) {
        var panel = new JPanel(new MigLayout("wrap 1"));
        Map<String,JCheckBox> boxes = new LinkedHashMap<>();
        for (Account account : offered) {
            boolean selected = archive.ledgers().stream().anyMatch(l -> l.login().equals(login.id()) &&
                    l.account().key().equals(account.key()) && l.managed());
            var box = new JCheckBox(account.toString(), selected || offered.size() == 1);
            panel.add(box);
            boxes.put(account.key(), box);
        }
        var scroll = new JScrollPane(panel);
        scroll.setPreferredSize(new Dimension(480, Math.min(350, 48 + offered.size()*34)));
        if (JOptionPane.showConfirmDialog(frame, scroll, "Zu verwaltende Konten auswählen",
                JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION) throw new CancellationException();
        Set<String> selected = new HashSet<>();
        boxes.forEach((key,box) -> { if (box.isSelected()) selected.add(key); });
        return selected;
    }

    private Bank open(Login login, String pin, Function<String,String> tan, Function<Map<String,String>,String> method) {
        return new EasyFinBank(login, pin, tan, method, names -> onEdt(() -> {
            if (names.isEmpty()) return JOptionPane.showInputDialog(frame,
                    "Bitte die bei der Bank hinterlegte Bezeichnung des TAN-Mediums eingeben.\nBei Sparkassen-pushTAN kann das eine Zustellgruppe sein, z. B. „Alle Geräte“.",
                    "TAN-Medium für " + login.label(), JOptionPane.QUESTION_MESSAGE);
            return (String) JOptionPane.showInputDialog(frame, "Welches TAN-Medium möchtest du verwenden?",
                    "TAN-Medium für " + login.label(), JOptionPane.QUESTION_MESSAGE,
                    null, names.toArray(), names.getFirst());
        }));
    }
    private void refresh(Set<UUID> ids) {
        run("Abruf wird vorbereitet …", () -> {
            var result = Refresh.run(archive, ids, this::open, this::pin, this::tan, this::method,
                    text -> SwingUtilities.invokeLater(() -> status.setText(text)));
            if (result.completed() > 0) store.save(result.archive());
            return result;
        }, result -> {
            archive = result.archive();
            rebuild();
            status.setText(result.completed() + " Konto/Konten aktualisiert.");
            if (!result.errors().isEmpty()) JOptionPane.showMessageDialog(frame, String.join("\n", result.errors()),
                    "Abrufhinweise", JOptionPane.WARNING_MESSAGE);
        });
    }

    private String pin(Login l) { return onEdt(() -> secret("Banking-PIN für " + l.label())); }
    private String tan(String text) { return onEdt(() -> secret(text)); }
    private String secret(String prompt) {
        var input = new JPasswordField(22);
        int choice = JOptionPane.showConfirmDialog(frame, new Object[]{prompt, input}, "Bankauthentifizierung",
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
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
            Object choice = JOptionPane.showInputDialog(frame, "TAN-Verfahren auswählen", "Bankauthentifizierung",
                    JOptionPane.QUESTION_MESSAGE, null, labels.keySet().toArray(), labels.keySet().iterator().next());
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
        setBusy(true);
        status.setText(message);
        new SwingWorker<T,Void>() {
            @Override protected T doInBackground() throws Exception { return action.call(); }
            @Override protected void done() {
                try { done.accept(get()); }
                catch (Exception e) {
                    Throwable cause = e instanceof ExecutionException ? e.getCause() : e;
                    status.setText(Refresh.message(cause).lines().findFirst().orElse("Vorgang fehlgeschlagen"));
                    if (!Refresh.cancelled(cause)) JOptionPane.showMessageDialog(frame, Refresh.message(cause),
                            "Vorgang fehlgeschlagen", JOptionPane.ERROR_MESSAGE);
                } finally { setBusy(false); }
            }
        }.execute();
    }
}
