package de.iluzio.cashonaut;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import org.junit.jupiter.api.Test;
import org.kapott.hbci.GV.HBCIJob;
import org.kapott.hbci.GV_Result.GVRKUms;
import org.kapott.hbci.callback.*;
import org.kapott.hbci.manager.HBCIUtils;
import org.kapott.hbci.structures.*;
import static org.junit.jupiter.api.Assertions.*;

class BookedBalanceTest extends PotFixture {
    @Test void existingEasyFinCallbackExposesBookedStatementEvenWithoutTurnovers() {
        HBCIUtils.initThread(new Properties(), new HBCICallbackConsole());
        try {
            var result = new GVRKUms();
            result.appendMT940Data("\r\n:20:TEST\r\n:25:12345678/123456\r\n:28C:1/1\r\n" +
                    ":60F:C261129EUR5000,00\r\n:62F:C261130EUR5000,00\r\n-");
            var passedOn = new AtomicInteger();
            var delegate = (HBCICallback) Proxy.newProxyInstance(getClass().getClassLoader(),
                    new Class<?>[]{HBCICallback.class}, (proxy, method, args) -> { passedOn.incrementAndGet(); return null; });
            var job = (HBCIJob<?>) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{HBCIJob.class},
                    (proxy, method, args) -> result);
            var captured = new AtomicReference<GVRKUms>();
            var callback = new TanMediaCallback(delegate, "", names -> "", captured::set);
            callback.status(null, HBCICallback.STATUS_SEND_TASK, job);
            assertNull(captured.get());
            callback.status(null, HBCICallback.STATUS_SEND_TASK_DONE, job);
            assertSame(result, captured.get());
            assertEquals(2, passedOn.get());
            assertTrue(result.getFlatData().isEmpty());
            var value = EasyFinBank.closingBalance(captured.get().getDataPerDay(), account);
            assertNotNull(value);
            assertEquals(0, new BigDecimal("5000").compareTo(value.amount()));
            assertEquals("EUR", value.currency());
            assertEquals(LocalDate.of(2026, 11, 30), value.asOf().atZone(ZoneId.systemDefault()).toLocalDate());
        } finally {
            HBCIUtils.doneThread();
        }
    }

    @Test void camtUsesClosingBookedBalanceAndIgnoresAvailableBalance() {
        String report = """
                <Document xmlns="urn:iso:std:iso:20022:tech:xsd:camt.052.001.08"><BkToCstmrAcctRpt>
                <Rpt><Id>1</Id><Acct><Id><IBAN>DE1</IBAN></Id><Ccy>EUR</Ccy></Acct>
                <Bal><Tp><CdOrPrtry><Cd>OPBD</Cd></CdOrPrtry></Tp><Amt Ccy="EUR">150.00</Amt>
                <CdtDbtInd>CRDT</CdtDbtInd><Dt><Dt>2026-11-29</Dt></Dt></Bal>
                <Bal><Tp><CdOrPrtry><Cd>CLBD</Cd></CdOrPrtry></Tp><Amt Ccy="EUR">25.12</Amt>
                <CdtDbtInd>DBIT</CdtDbtInd><Dt><Dt>2026-11-30</Dt></Dt></Bal></Rpt>
                </BkToCstmrAcctRpt></Document>
                """;
        for (String code : List.of("CLBD", "CLAV")) {
            var days = new ArrayList<GVRKUms.BTag>();
            var xml = report.replace("CLBD", code).getBytes(java.nio.charset.StandardCharsets.UTF_8);
            new org.kapott.hbci.GV.parsers.ParseCamt05200108().parse(new java.io.ByteArrayInputStream(xml), days);
            BookedBalance actual = EasyFinBank.closingBalance(days, account);
            if ("CLAV".equals(code)) assertNull(actual);
            else assertEquals(new BigDecimal("-25.12"), actual.amount());
        }
    }

    private GVRKUms.BTag day(String amount, String currency, Instant asOf) {
        var day = new GVRKUms.BTag();
        day.end = new Saldo();
        day.end.timestamp = asOf == null ? null : Date.from(asOf);
        day.end.value = new Value(amount, currency);
        return day;
    }

    @Test void finalStatementTakesPrecedenceOverSameDayIntermediateBalanceInEitherOrder() {
        var intermediate = day("90", "EUR", AS_OF);
        intermediate.endtype = 'M';
        var closing = day("80", "EUR", AS_OF);
        closing.endtype = 'F';
        var expected = new BookedBalance(new BigDecimal("80"), "EUR", AS_OF);
        assertEquals(expected, EasyFinBank.closingBalance(List.of(intermediate, closing), account));
        assertEquals(expected, EasyFinBank.closingBalance(List.of(closing, intermediate), account));
    }

    @Test void missingAmbiguousForeignOrUnrelatedClosingBalancesAreNotGuessed() {
        var latest = day("0", "EUR", AS_OF);
        var earlier = day("15", "EUR", AS_OF.minusSeconds(1));
        var unrelated = day("20", "EUR", AS_OF.plusSeconds(5));
        unrelated.my = new Konto();
        unrelated.my.iban = "DE2";
        var snapshot = EasyFinBank.closingBalance(List.of(latest, earlier, unrelated,
                day("5", "EUR", null), day("50", "USD", AS_OF.plusSeconds(10))), account);
        assertEquals(new BookedBalance(BigDecimal.ZERO, "EUR", AS_OF), snapshot);
        assertNull(EasyFinBank.closingBalance(List.of(latest, day("5", "EUR", AS_OF)), account));
        assertNull(EasyFinBank.closingBalance(List.of(new GVRKUms.BTag()), account));
    }
}
