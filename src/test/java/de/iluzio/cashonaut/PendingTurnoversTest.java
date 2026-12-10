package de.iluzio.cashonaut;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.kapott.hbci.GV.parsers.ParseCamt05200108;
import org.kapott.hbci.GV_Result.GVRKUms;
import org.kapott.hbci.callback.HBCICallbackConsole;
import org.kapott.hbci.manager.HBCIUtils;
import static org.junit.jupiter.api.Assertions.*;

class PendingTurnoversTest extends PotFixture {
    private static String camt(String iban, String entry) {
        return """
                <Document xmlns="urn:iso:std:iso:20022:tech:xsd:camt.052.001.08"><BkToCstmrAcctRpt>
                <Rpt><Id>1</Id><Acct><Id><IBAN>%s</IBAN></Id><Ccy>EUR</Ccy></Acct>%s</Rpt>
                </BkToCstmrAcctRpt></Document>
                """.formatted(iban, entry);
    }

    private static void parse(String xml, List<GVRKUms.BTag> days) {
        new ParseCamt05200108().parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)), days);
    }

    @Test void camtSnapshotSurvivesRestartAndIsReplacedOnlyByExplicitReports(@TempDir Path dir) throws Exception {
        String purchase = """
                <Ntry><Amt Ccy="EUR">12.34</Amt><CdtDbtInd>DBIT</CdtDbtInd><Sts><Cd>PDNG</Cd></Sts>
                <ValDt><Dt>2026-11-12</Dt></ValDt><AcctSvcrRef>REF1</AcctSvcrRef>
                <AddtlNtryInf>Kartenzahlung</AddtlNtryInf></Ntry>
                """;
        var result = new GVRKUms();
        parse(camt(account.iban(), purchase), result.getDataPerDayUnbooked());
        var received = EasyFinBank.turnovers(account, result.getFlatData(), result);
        assertTrue(received.pendingComplete());
        assertNull(received.balance());
        var pending = received.entries().getFirst();
        assertEquals(Status.PENDING, pending.status());
        assertEquals(new BigDecimal("-12.34"), pending.amount());
        assertEquals("EUR", pending.currency());

        var store = new WorkbookStore(dir.resolve("Konten.xlsx"));
        store.load();
        var archive = new Archive(List.of(login), List.of(empty.merge(received)));
        store.save(archive);
        var saved = store.load().ledgers().getFirst();
        assertEquals(List.of(pending), saved.entries());
        assertEquals(saved, saved.merge(EasyFinBank.turnovers(account, List.of(), null)));
        assertEquals(saved, saved.merge(EasyFinBank.turnovers(account, List.of(), new GVRKUms())));

        var booked = new GVRKUms();
        parse(camt(account.iban(), purchase.replace("PDNG", "BOOK")), booked.getDataPerDay());
        parse(camt(account.iban(), ""), booked.getDataPerDayUnbooked());
        var cleared = saved.merge(EasyFinBank.turnovers(account, booked.getFlatData(), booked));
        assertEquals(1, cleared.entries().size());
        assertEquals(Status.BOOKED, cleared.entries().getFirst().status());
        assertEquals(pending.amount(), cleared.entries().getFirst().amount());
    }

    @Test void mt942IsIndependentOfBookedLinesAndPreservesTheLastCompleteSnapshot() {
        HBCIUtils.initThread(new Properties(), new HBCICallbackConsole());
        try {
            var usd = new Account("key", "Test", "DE1", Map.of("Währung", "USD"));
            String header = "\r\n:20:TEST\r\n:25:DE1\r\n:28C:1/1\r\n";
            var result = new GVRKUms();
            result.appendMT940Data(header + ":60F:C261112USD100,00\r\n:61:2611121112D12,34NTRFREF\r\n:62F:C261112USD87,66\r\n-");
            String pending = header + ":34F:USD0,\r\n:13D:2611121200+0100\r\n:61:2611121112D12,34NTRFREF\r\n-";
            result.appendMT942Data(pending);
            result.storeResult("notbooked", pending);
            EasyFinBank.finishMt942Block(result);
            var received = EasyFinBank.turnovers(usd, result.getFlatData(), result);
            assertTrue(received.pendingComplete());
            assertEquals(List.of(Status.BOOKED, Status.PENDING), received.entries().stream().map(Entry::status).toList());
            assertEquals(new BigDecimal("-12.34"), received.entries().getLast().amount());
            assertEquals("USD", received.entries().getLast().currency());
            assertEquals(new BigDecimal("87.66"), received.balance().amount());

            var zero = new GVRKUms();
            zero.appendMT942Data(header + ":34F:USD0,\r\n:13D:2611121200+0100\r\n:90D:0USD0,\r\n:90C:0USD0,\r\n-");
            assertTrue(EasyFinBank.turnovers(usd, List.of(), zero).pendingComplete());
            result.restMT942.append("unvollständig");
            var partial = EasyFinBank.turnovers(usd, result.getFlatData(), result);
            assertFalse(partial.pendingComplete());
            assertEquals(List.of(Status.BOOKED), partial.entries().stream().map(Entry::status).toList());
            result.restMT942.setLength(0);
            parse(camt("DE2", ""), result.getDataPerDayUnbooked());
            assertFalse(EasyFinBank.turnovers(usd, result.getFlatData(), result).pendingComplete());
        } finally { HBCIUtils.doneThread(); }
    }
}
