package de.iluzio.cashonaut;

import de.deltatree.pub.apis.easyfin.*;
import java.time.*;
import java.util.*;
import java.util.function.Function;
import org.kapott.hbci.GV.HBCIJobImpl;
import org.kapott.hbci.GV_Result.GVRKUms;
import org.kapott.hbci.GV_Result.GVRKUms.UmsLine;
import org.kapott.hbci.manager.HBCIUtils;
import org.kapott.hbci.structures.*;

final class EasyFinBank implements Bank {
    private final EasyFin client;
    private volatile GVRKUms statement;
    private final GetTurnoversModeEnum mode;
    private final Map<String,Konto> discovered = new LinkedHashMap<>();

    EasyFinBank(Login login, String pin, Function<String,String> tan, Function<Map<String,String>,String> method,
                Function<List<String>,String> medium) {
        mode = login.camt() ? GetTurnoversModeEnum.KUmsAllCamt : GetTurnoversModeEnum.KUmsAll;
        var session = (DefaultEasyFin) EasyFinFactory.builder().bankData("^" + java.util.regex.Pattern.quote(login.bank()) + "$").userId(login.user())
                .customerId(login.customer()).pin(pin).tanMethodSelector(method)
                .tanCallback(context -> tan.apply(context.getOrDefault("challenge", "TAN eingeben")))
                .build();
        session.setCallback(new TanMediaCallback(session.getCallback(), login.tanMedium(), medium, result -> {
            finishMt942Block(result);
            statement = result;
        }));
        client = session;
    }

    static void finishMt942Block(GVRKUms result) {
        String raw = result.getResultData().getProperty("notbooked", "");
        int lastTag = raw.lastIndexOf("\r\n:");
        if (lastTag < 0 || !raw.startsWith("\r\n:61:", lastTag)) return;
        if (!raw.stripTrailing().endsWith("-") && hasMorePages(result)) return;
        // Swift.getTagValue in hbci4j 4.1.11 repeatedly returns a final :61: when
        // there is no following tag. Terminate it in the parser buffer before EasyFin reads it.
        result.appendMT942Data("\r\n:99:");
    }

    private static boolean hasMorePages(GVRKUms result) {
        return result.getParentJob() instanceof HBCIJobImpl job && job.redo() != null;
    }

    @Override public List<Account> accounts() {
        discovered.clear();
        List<Account> result = new ArrayList<>();
        for (Konto k : client.getAccounts()) {
            String key = str(k.iban);
            if (key.isBlank()) {
                if (str(k.number).isBlank()) throw new IllegalStateException("Konto ohne Kontokennung.");
                key = String.join("/", str(k.country), str(k.blz), k.number, str(k.subnumber));
            }
            if (discovered.put(key, k) != null) throw new IllegalStateException("Mehrdeutige Kontokennung: " + key);
            Map<String,String> fields = new TreeMap<>();
            accountFields(fields, "", k);
            String label = String.join(" ", str(k.type), str(k.name)).strip();
            result.add(new Account(key, label.isEmpty() ? key : label, str(k.iban), fields));
        }
        return result;
    }

    @Override public Fetch fetch(Account account) {
        Konto k = discovered.get(account.key());
        if (k == null) throw new IllegalStateException("Konto wird von der Bank derzeit nicht angeboten.");
        if (mode == GetTurnoversModeEnum.KUmsAllCamt) prepareCamtAccount(k);
        statement = null;
        try {
            var booked = client.getTurnoversAsStream(k, mode).toList();
            return turnovers(account, booked, statement);
        } finally {
            statement = null;
        }
    }

    // EasyFin returns only booked lines, after checking the dialog and job for errors.
    // The callback retains the separate pending reports from that same job.
    static Fetch turnovers(Account account, List<UmsLine> booked, GVRKUms statement) {
        var entries = new ArrayList<Entry>();
        for (var line : booked) entries.add(convert(line));
        if (statement == null) return new Fetch(entries, false);

        var balance = closingBalance(statement.getDataPerDay(), account);
        var reports = statement.getDataPerDayUnbooked();
        if (reports.isEmpty() || hasMorePages(statement) || !statement.restMT942.isEmpty()
                || reports.stream().anyMatch(report -> !usablePendingReport(report, account)))
            return new Fetch(entries, false, balance);
        for (var report : reports) {
            for (var line : report.lines) {
                String currency = line.value.getCurr();
                // hbci4j assumes EUR for MT942 lines without an opening or closing balance.
                if (!line.isCamt && report.start == null && report.end == null) {
                    if (report.my != null && !str(report.my.curr).isBlank()) currency = report.my.curr;
                    else currency = account.details().getOrDefault("Währung", "");
                }
                entries.add(convert(line, Status.PENDING, currency));
            }
        }
        return new Fetch(entries, true, balance);
    }

    private static boolean usablePendingReport(GVRKUms.BTag report, Account account) {
        var own = report.my;
        if (own == null) return !report.lines.isEmpty();
        String iban = str(own.iban);
        String number = account.details().getOrDefault("Nummer", "");
        if (!iban.isBlank() && !account.iban().isBlank()) {
            // MT942 tag 25 may contain just the national account number in this field.
            return iban.equalsIgnoreCase(account.iban()) || sameAccountNumber(iban, number);
        }
        String bank = account.details().getOrDefault("BLZ", "");
        if (!str(own.number).isBlank() && !number.isBlank() && !sameAccountNumber(own.number, number)) return false;
        if (!str(own.blz).isBlank() && !bank.isBlank() && !own.blz.equals(bank)) return false;
        // A missing section yields no reports. An empty parsed report must still identify an account.
        return !report.lines.isEmpty() || !iban.isBlank() || !str(own.number).isBlank();
    }

    private static boolean sameAccountNumber(String first, String second) {
        return first.replaceFirst("^0+(?=[0-9])", "").equals(second.replaceFirst("^0+(?=[0-9])", ""));
    }

    static void prepareCamtAccount(Konto k) {
        if (str(k.iban).isBlank())
            throw new IllegalStateException("Für den camt-Abruf fehlt die IBAN in den Kontodaten der Bank.");
        if (!str(k.bic).isBlank()) return;

        // Use the account's own routing code. A login can also offer accounts at another bank.
        if (k.iban.matches("DE[0-9]{20}") && HBCIUtils.checkIBANCRC(k.iban)) {
            var bank = HBCIUtils.getBankInfo(k.iban.substring(4, 12));
            if (bank != null && !str(bank.getBic()).isBlank()) {
                k.bic = bank.getBic();
                return;
            }
        }
        throw new IllegalStateException("Für den camt-Abruf fehlt die BIC. Sie ließ sich auch im Bankverzeichnis nicht ermitteln.");
    }

    // The line-level saldo may be calculated from an unknown opening balance.
    // Only use dated closing balances from the booked part of the same turnover job.
    static BookedBalance closingBalance(List<GVRKUms.BTag> days, Account account) {
        BookedBalance latest = null;
        boolean ambiguous = false;
        boolean latestFinal = false;
        String currency = account.details().getOrDefault("Währung", "");
        for (var day : days) {
            Saldo end = day.end;
            if (end == null || end.timestamp == null || end.value == null) continue;
            if (day.my != null && !str(day.my.iban).isBlank() && !account.iban().isBlank()
                    && !day.my.iban.equalsIgnoreCase(account.iban())) continue;
            String unit = str(end.value.getCurr());
            if (unit.isBlank() || (!currency.isBlank() && !currency.equals(unit))) continue;
            var candidate = new BookedBalance(end.value.getBigDecimalValue(), unit, end.timestamp.toInstant());
            int order = latest == null ? 1 : candidate.asOf().compareTo(latest.asOf());
            // MT940 can report intermediate and final balances for the same statement date.
            boolean isFinal = day.endtype == 'F';
            if (order == 0) order = Boolean.compare(isFinal, latestFinal);
            if (order > 0) {
                latest = candidate;
                latestFinal = isFinal;
                ambiguous = false;
            } else if (order == 0 && !candidate.equals(latest)) {
                ambiguous = true;
            }
        }
        return ambiguous ? null : latest;
    }

    static Entry convert(UmsLine u) {
        Objects.requireNonNull(u.value, "Betrag fehlt");
        return convert(u, Status.BOOKED, u.value.getCurr());
    }

    private static Entry convert(UmsLine u, Status status, String currency) {
        Map<String,String> fields = new TreeMap<>();
        put(fields, "Kundenreferenz", u.customerref, "Bankreferenz", u.instref, "Umsatz-ID", u.id,
                "End-to-End-ID", u.endToEndId, "Mandats-ID", u.mandateId, "GVC", u.gvcode,
                "Zusatzinformationen", u.additional, "Primanota", u.primanota, "Zusatzschlüssel", u.addkey,
                "Purpose Code", u.purposecode, "SEPA", u.isSepa, "camt", u.isCamt, "Storno", u.isStorno);
        money(fields, "Originalbetrag", u.orig_value);
        money(fields, "Gebühr", u.charge_value);
        if (u.saldo != null && status == Status.BOOKED) {
            money(fields, "Saldo", u.saldo.value);
            if (u.saldo.timestamp != null) fields.put("Saldostand", u.saldo.timestamp.toInstant().toString());
        }
        Konto k = u.other;
        if (k != null) accountFields(fields, "Gegenkonto ", k);
        List<String> usage = u.usage == null ? List.of() : u.usage;
        for (int i = 0; i < usage.size(); i++) fields.put("Verwendungszweck " + (i+1), usage.get(i));
        String reference = "";
        for (String ref : Arrays.asList(u.id, u.instref)) {
            if (ref != null && !Set.of("", "NONREF", "NOTPROVIDED", "EREF+NOTPROVIDED", "0")
                    .contains(ref.strip().toUpperCase(Locale.ROOT))) {
                reference = ref.strip();
                break;
            }
        }
        return new Entry(UUID.randomUUID(), status, date(u.bdate), date(u.valuta),
                u.value.getBigDecimalValue(), Objects.requireNonNull(currency), k == null ? "" :
                String.join(" ", str(k.name), str(k.name2)).strip(), k == null ? "" : str(k.iban),
                String.join("\n", usage), str(u.text), reference, fields);
    }

    private static void accountFields(Map<String,String> fields, String prefix, Konto k) {
        Map<String,String> data = new TreeMap<>();
        put(data, "Land", k.country, "BLZ", k.blz, "Nummer", k.number, "Unterkonto", k.subnumber,
                "Kontoart", k.acctype, "Bezeichnung", k.type, "Währung", k.curr, "Kunden-ID", k.customerid,
                "Name", k.name, "Name 2", k.name2, "BIC", k.bic, "IBAN", k.iban, "Gläubiger-ID", k.creditorid);
        if (k.limit != null) {
            put(data, "Limittyp", k.limit.type, "Limittage", k.limit.days);
            money(data, "Limit", k.limit.value);
        }
        if (k.allowedGVs != null) {
            for (int i = 0; i < k.allowedGVs.size(); i++)
                data.put("Geschäftsvorfall " + (i+1), String.valueOf(k.allowedGVs.get(i)));
        }
        data.forEach((name,value) -> fields.put(prefix + name, value));
    }

    private static void put(Map<String,String> fields, Object... pairs) {
        for (int i = 0; i < pairs.length; i += 2)
            if (pairs[i+1] != null) fields.put((String)pairs[i], pairs[i+1].toString());
    }
    private static void money(Map<String,String> fields, String name, Value v) {
        if (v != null) put(fields, name, v.getBigDecimalValue().toPlainString(), name + " Währung", v.getCurr());
    }
    private static LocalDate date(Date d) {
        return d == null ? null : d.toInstant().atZone(ZoneId.systemDefault()).toLocalDate();
    }
    private static String str(String s) { return Objects.toString(s, ""); }
    @Override public void close() { client.clean(); }
}
