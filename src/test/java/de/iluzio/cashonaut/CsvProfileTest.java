package de.iluzio.cashonaut;

import java.nio.charset.*;
import java.util.*;
import java.time.format.DateTimeParseException;
import javax.swing.SwingUtilities;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CsvProfileTest {
    private static final byte[] SAMPLE = ("\ufeff\"Konto\";\"Beispiel\"\n\n"
            + "\"Buchungsdatum\";\"Wertstellung\";\"Zahlungspflichtige*r\";\"Zahlungsempfänger*in\";"
            + "\"Verwendungszweck\";\"Betrag (€)\";\"Hinweis\"\n\n"
            + "\"20.12.24\";\"21.12.24\";\"Ich\";\"Laden\";\"Einkauf;\nTeil 2\";\"-1.234,56\";\"Test\"\n"
            + "\"19.12.24\";\"\";\"Firma\";\"Ich\";\"\";\"1.200\";\"\"\n").getBytes(StandardCharsets.UTF_8);

    @Test void detectsMetadataAndMapsCounterpartiesByDirection() throws Exception {
        var p = CsvSample.detect(SAMPLE);
        assertEquals(3, p.header());
        assertEquals(5, p.first());
        assertEquals("dd.MM.yy", p.dateFormat());
        assertEquals(CsvProfile.Order.DESC, p.order());
        var rows = CsvSample.read(SAMPLE, p.charset(), p.separator(), p.quote());
        var debit = p.interpret(rows.get(4));
        assertEquals("2024-12-20", debit.get("Buchungsdatum"));
        assertEquals("Laden", debit.get("Gegenpartei"));
        assertEquals("Einkauf;\nTeil 2", debit.get("Verwendungszweck"));
        assertEquals("-1234.56", debit.get("Betrag"));
        assertEquals("Test", debit.get("CSV · Hinweis"));
        assertFalse(debit.containsKey("Saldo"));
        var credit = p.interpret(rows.get(5));
        assertEquals("Firma", credit.get("Gegenpartei"));
        assertEquals("1200", credit.get("Betrag"));
    }

    @Test void detectsOtherSeparatorsAndWesternEncoding() throws Exception {
        for (String delimiter : List.of(",", "\t", "|")) {
            var bytes = ("Datum;Betrag;Währung\n2023-04-04;1.25;EUR\n2023-04-05;2;EUR"
                    .replace(";", delimiter)).getBytes(Charset.forName("windows-1252"));
            var p = CsvSample.detect(bytes);
            assertEquals("windows-1252", p.charset());
            assertEquals(delimiter.charAt(0), p.separator());
            assertEquals(".", String.valueOf(p.decimal()));
            assertEquals(CsvProfile.Order.ASC, p.order());
            assertEquals("yyyy-MM-dd", p.dateFormat());
            assertThrows(DateTimeParseException.class, () -> p.interpret(List.of("2023-02-29", "1.25", "EUR")));
            assertThrows(IllegalArgumentException.class, () -> p.interpret(List.of("2023-02-28", "1,25", "EUR")));
        }
    }

    static CsvProfile example() throws Exception {
        var p = CsvSample.detect(SAMPLE);
        return new CsvProfile("Privat", p.charset(), p.separator(), p.quote(), p.header(), p.first(),
                p.dateFormat(), p.decimal(), p.order(), p.headers(), p.fields());
    }

    @Test void editorRoundTripWithoutSampleData() throws Exception {
        var expected = example();
        SwingUtilities.invokeAndWait(() -> {
            var editor = new CsvProfileEditor(null);
            try { editor.load(SAMPLE); }
            catch (Exception ex) { throw new AssertionError(ex); }
            assertThrows(IllegalArgumentException.class, editor::result);
            editor.name.setText("Privat");
            var profile = editor.result();
            assertEquals(expected, profile);
            assertEquals(profile, new CsvProfileEditor(profile).result());
            assertFalse(new com.google.gson.Gson().toJson(profile).contains("Einkauf"));
        });
    }
}
