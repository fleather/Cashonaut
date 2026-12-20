package de.iluzio.cashonaut;

import java.io.IOException;
import java.util.*;
import java.util.function.*;
import java.util.concurrent.CancellationException;
import org.kapott.hbci.exceptions.InvalidUserDataException;
import org.kapott.hbci.exceptions.NoValueGivenException;
import org.kapott.hbci.exceptions.ProcessException;
import org.kapott.hbci.status.HBCIStatus;

final class Refresh {
    record Result(Archive archive, int completed, List<String> errors) {}

    static Result runAndSave(WorkbookStore store, Archive start, Set<UUID> selected, Bank.Factory factory,
                             Function<Login,String> pin, Function<String,String> tan,
                             Function<Map<String,String>,String> method, Consumer<String> progress) throws IOException {
        return runAndSave(store, start, selected, factory, pin, tan, method, progress, Ledger::merge);
    }

    static Result runAndSave(WorkbookStore store, Archive start, Set<UUID> selected, Bank.Factory factory,
                             Function<Login,String> pin, Function<String,String> tan,
                             Function<Map<String,String>,String> method, Consumer<String> progress,
                             BiFunction<Ledger,Fetch,Ledger> merge) throws IOException {
        store.backupBeforeRefresh();
        Result result = run(start, selected, factory, pin, tan, method, progress, merge);
        if (result.completed() > 0) store.save(result.archive());
        return result;
    }

    static Result run(Archive start, Set<UUID> selected, Bank.Factory factory, Function<Login,String> pin,
                      Function<String,String> tan, Function<Map<String,String>,String> method,
                      Consumer<String> progress) {
        return run(start, selected, factory, pin, tan, method, progress, Ledger::merge);
    }

    private static Result run(Archive start, Set<UUID> selected, Bank.Factory factory, Function<Login,String> pin,
                      Function<String,String> tan, Function<Map<String,String>,String> method,
                      Consumer<String> progress, BiFunction<Ledger,Fetch,Ledger> merge) {
        Archive archive = start;
        List<String> errors = new ArrayList<>();
        int completed = 0;
        for (Login login : start.logins()) {
            var ledgers = start.ledgers().stream().filter(l -> l.managed() && l.login().equals(login.id())
                    && selected.contains(l.id())).toList();
            if (ledgers.isEmpty()) continue;
            try {
                progress.accept(login.label() + " – Konten werden ermittelt …");
                try (Bank bank = factory.open(login, pin.apply(login), tan, method)) {
                    Map<String, Account> offered = new HashMap<>();
                    for (Account account : bank.accounts()) {
                        if (offered.put(account.key(), account) != null)
                            throw new IllegalStateException("Die Bank hat eine Kontokennung mehrfach geliefert.");
                    }
                    for (Ledger ledger : ledgers) {
                        progress.accept(login.label() + " – " + ledger.account() + " wird abgerufen …");
                        try {
                            Account current = offered.get(ledger.account().key());
                            if (current == null)
                                throw new IllegalStateException("Konto wird von der Bank derzeit nicht angeboten.");
                            Ledger configured = ledger.configure(current, ledger.managed());
                            archive = archive.replace(merge.apply(configured, bank.fetch(configured.account())));
                            completed++;
                        } catch (RuntimeException e) {
                            errors.add(ledger.account() + ": " + message(e));
                            if (cancelled(e)) break;
                        }
                    }
                }
            } catch (RuntimeException e) {
                errors.add(login.label() + ": " + message(e));
            }
        }
        return new Result(archive, completed, List.copyOf(errors));
    }

    static boolean cancelled(Throwable e) {
        for (; e != null; e = e.getCause()) if (e instanceof CancellationException) return true;
        return false;
    }
    static String message(Throwable e) {
        if (cancelled(e)) return "Abgebrochen";
        String summary = Objects.toString(e.getMessage(), e.getClass().getSimpleName());
        Set<String> details = new LinkedHashSet<>();
        for (Throwable cause = e; cause != null; cause = cause.getCause()) {
            if (cause instanceof ProcessException process && process.getMsgStatus() != null) {
                addErrors(details, process.getMsgStatus().globStatus);
                addErrors(details, process.getMsgStatus().segStatus);
            } else if (cause instanceof InvalidUserDataException || cause instanceof NoValueGivenException) {
                String detail = cause.getMessage();
                if (detail != null && !detail.isBlank() && !summary.contains(detail)) details.add(detail);
            }
        }
        return details.isEmpty() ? summary : summary + "\n" + String.join("\n", details);
    }

    private static void addErrors(Set<String> errors, HBCIStatus status) {
        if (status == null) return;
        for (var reply : status.getErrors()) {
            errors.add(reply.code + " – " + Objects.toString(reply.text, "Bankfehler"));
        }
    }
}
