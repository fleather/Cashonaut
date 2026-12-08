package de.iluzio.cashonaut;

import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.function.Function;
import java.util.function.Consumer;
import org.kapott.hbci.GV.HBCIJob;
import org.kapott.hbci.GV_Result.GVRKUms;
import org.kapott.hbci.callback.HBCICallback;
import org.kapott.hbci.passport.HBCIPassport;

final class TanMediaCallback implements HBCICallback {
    private final HBCICallback delegate;
    private final Function<List<String>,String> select;

    private final Consumer<GVRKUms> bookedStatements;

    TanMediaCallback(HBCICallback delegate, Function<List<String>,String> select) {
        this(delegate, select, result -> {});
    }

    TanMediaCallback(HBCICallback delegate, Function<List<String>,String> select, Consumer<GVRKUms> bookedStatements) {
        this.bookedStatements = bookedStatements;
        this.delegate = delegate;
        this.select = select;
    }

    @Override public void callback(HBCIPassport passport, int reason, String message, int type, StringBuffer data) {
        if (reason != NEED_PT_TANMEDIA) {
            delegate.callback(passport, reason, message, type, data);
            return;
        }
        var names = Arrays.stream(data.toString().split("[|]")).filter(s -> !s.isBlank()).distinct().toList();
        String name = names.size() == 1 ? names.getFirst() : select.apply(names);
        if (name == null || name.isBlank()) throw new CancellationException();
        if (!names.isEmpty() && !names.contains(name)) throw new IllegalArgumentException("Unbekanntes TAN-Medium");
        data.replace(0, data.length(), name);
    }

    @Override public void log(String message, int level, Date date, StackTraceElement trace) {
        delegate.log(message, level, date, trace);
    }
    @Override public void status(HBCIPassport passport, int tag, Object[] values) {
        if (tag == STATUS_SEND_TASK_DONE && values != null)
            for (Object value : values) captureStatement(value);
        delegate.status(passport, tag, values);
    }
    @Override public void status(HBCIPassport passport, int tag, Object value) {
        if (tag == STATUS_SEND_TASK_DONE) captureStatement(value);
        delegate.status(passport, tag, value);
    }
    private void captureStatement(Object value) {
        if (value instanceof HBCIJob<?> job && job.getJobResult() instanceof GVRKUms turnovers)
            bookedStatements.accept(turnovers);
    }

    @Override public boolean useThreadedCallback(HBCIPassport passport, int reason, String message, int type,
                                                  StringBuffer data) {
        return delegate.useThreadedCallback(passport, reason, message, type, data);
    }
}
