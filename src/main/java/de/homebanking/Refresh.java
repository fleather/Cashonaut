package de.homebanking;

import java.util.*;
import java.util.function.*;
import java.util.concurrent.CancellationException;
import org.kapott.hbci.exceptions.ProcessException;
import org.kapott.hbci.status.HBCIStatus;

final class Refresh {
    record Result(Archive archive, int completed, List<String> errors) {}

    static Result run(Archive start, Set<UUID> selected, Bank.Factory factory, Function<Login,String> pin,
                      Function<String,String> tan, Function<Map<String,String>,String> method,
                      Consumer<String> progress) {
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
                    bank.accounts();
                    for (Ledger ledger : ledgers) {
                        progress.accept(login.label() + " – " + ledger.account() + " wird abgerufen …");
                        try {
                            archive = archive.replace(ledger.merge(bank.fetch(ledger.account())));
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
        Set<String> bankErrors = new LinkedHashSet<>();
        for (Throwable cause = e; cause != null; cause = cause.getCause()) {
            if (cause instanceof ProcessException process && process.getMsgStatus() != null) {
                addErrors(bankErrors, process.getMsgStatus().globStatus);
                addErrors(bankErrors, process.getMsgStatus().segStatus);
            }
        }
        return bankErrors.isEmpty() ? summary : summary + "\n" + String.join("\n", bankErrors);
    }

    private static void addErrors(Set<String> errors, HBCIStatus status) {
        if (status == null) return;
        for (var reply : status.getErrors()) {
            errors.add(reply.code + " – " + Objects.toString(reply.text, "Bankfehler"));
        }
    }
}
