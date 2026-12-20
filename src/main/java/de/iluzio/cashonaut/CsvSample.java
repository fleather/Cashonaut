package de.iluzio.cashonaut;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.*;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.*;
import org.apache.commons.csv.*;
import static de.iluzio.cashonaut.CsvProfile.*;

final class CsvSample {
    static final String[] DATES = {"dd.MM.yyyy", "dd.MM.yy", "yyyy-MM-dd", "dd/MM/yyyy", "MM/dd/yyyy",
            "dd/MM/yy", "MM/dd/yy", "d.M.yyyy", "d.M.yy", "yyyyMMdd"};

    static List<List<String>> read(byte[] bytes, String charset, char separator, String quote) throws IOException {
        String text = Charset.forName(charset).newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        if (text.startsWith("\ufeff")) text = text.substring(1);
        var format = CSVFormat.DEFAULT.builder().setDelimiter(separator)
                .setQuote(quote.isEmpty() ? null : quote.charAt(0))
                .setIgnoreEmptyLines(false).setIgnoreSurroundingSpaces(true).get();
        try (var parser = CSVParser.parse(text, format)) {
            var rows = new ArrayList<List<String>>();
            for (var record : parser) rows.add(record.toList());
            return rows;
        } catch (UncheckedIOException ex) { throw ex.getCause(); }
    }

    static List<Field> guess(List<String> headers) {
        var fields = new ArrayList<>(headers.stream().map(Field::guess).toList());
        if (fields.contains(Field.PAYER) != fields.contains(Field.PAYEE)) {
            Collections.replaceAll(fields, Field.PAYER, Field.PARTY);
            Collections.replaceAll(fields, Field.PAYEE, Field.PARTY);
        }
        return fields;
    }

    static CsvProfile detect(byte[] bytes) throws IOException {
        String charset = "UTF-8";
        try {
            if (bytes.length >= 2 && ((bytes[0] == -1 && bytes[1] == -2) || (bytes[0] == -2 && bytes[1] == -1)))
                charset = "UTF-16";
            else StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes));
        }
        catch (CharacterCodingException ex) { charset = "windows-1252"; }
        String text = new String(bytes, Charset.forName(charset)).replaceFirst("^\ufeff", "");
        String quote = text.lines().limit(100).anyMatch(line -> line.contains("\"")) ? "\""
                : text.lines().limit(100).anyMatch(line -> line.stripLeading().startsWith("'")) ? "'" : "";
        CsvProfile best = null;
        int score = 0;
        for (char separator : new char[]{';', ',', '\t', '|'}) {
            List<List<String>> rows;
            try { rows = read(bytes, charset, separator, quote); }
            catch (IOException ex) { continue; }
            for (int i = 0; i < Math.min(rows.size() - 1, 100); i++) {
                var titles = rows.get(i);
                if (titles.size() < 2) continue;
                var fields = guess(titles);
                int known = (int) fields.stream().filter(f -> f != Field.EXTRA && f != Field.IGNORE).distinct().count();
                int rank = known * 100 + Math.min(titles.size(), 99);
                if (fields.contains(Field.DATE) && fields.contains(Field.AMOUNT)) rank += 2000;
                if (rank <= score) continue;
                score = rank;
                best = infer(rows, i, fields, charset, separator, quote);
            }
        }
        if (best == null) throw new IOException("Keine mehrspaltige CSV-Tabelle erkannt.");
        return best;
    }

    private static CsvProfile infer(List<List<String>> rows, int header, List<Field> fields,
                                    String charset, char separator, String quote) {
        int date = fields.indexOf(Field.DATE);
        int amount = fields.indexOf(Field.AMOUNT);
        int first = header + 1;
        String pattern = detectDate(rows, first, date, fields.size());
        var format = formatter(pattern);
        LocalDate previous = null;
        int direction = 0;
        int decimals = 0;
        for (int i = first; i < rows.size(); i++) {
            var row = rows.get(i);
            if (row.size() != fields.size()) continue;
            if (date < 0) {
                first = i;
                break;
            }
            LocalDate current;
            try { current = LocalDate.parse(row.get(date).strip(), format); }
            catch (DateTimeParseException ex) { continue; }
            if (previous == null) first = i;
            else direction += Integer.signum(current.compareTo(previous));
            previous = current;
            if (amount >= 0) {
                String value = row.get(amount).replaceAll("[^0-9.,]", "");
                int last = Math.max(value.lastIndexOf(','), value.lastIndexOf('.'));
                if (last >= 0) {
                    int vote = value.charAt(last) == ',' ? 1 : -1;
                    decimals += value.length() - last == 4 ? -vote : vote;
                }
            }
        }
        Order order = direction < 0 ? Order.DESC : direction > 0 ? Order.ASC : Order.UNKNOWN;
        return new CsvProfile("", charset, separator, quote, header + 1, first + 1, pattern,
                decimals < 0 ? '.' : ',', order, rows.get(header), fields);
    }

    private static String detectDate(List<List<String>> rows, int first, int date, int width) {
        if (date < 0) return DATES[0];
        String best = DATES[0];
        int most = 0;
        for (String candidate : DATES) {
            var format = formatter(candidate);
            int matches = 0;
            for (int i = first; i < Math.min(rows.size(), first + 50); i++) {
                var row = rows.get(i);
                if (row.size() != width) continue;
                try {
                    LocalDate.parse(row.get(date).strip(), format);
                    matches++;
                } catch (DateTimeParseException ignored) { }
            }
            if (matches > most) {
                most = matches;
                best = candidate;
            }
        }
        return best;
    }
}
