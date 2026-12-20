package de.iluzio.cashonaut;

import java.math.BigDecimal;
import java.util.*;
import java.util.regex.Pattern;
import javax.swing.RowFilter;

final class BookingFilter extends RowFilter<EntriesTable, Integer> {
    private static final Pattern WHITESPACE = Pattern.compile("\\s+", Pattern.UNICODE_CHARACTER_CLASS);
    private static final Pattern AMOUNT = Pattern.compile("([+-]?(?:[0-9]+(?:[.,][0-9]+)?|[.,][0-9]+))(?:€|EUR)?",
            Pattern.CASE_INSENSITIVE);

    private record Term(String text, BigDecimal amount, boolean signed) {
        Term(String token) {
            this(token.toLowerCase(Locale.ROOT), parseAmount(token), token.startsWith("-") || token.startsWith("+"));
        }

        boolean matchesAmount(BigDecimal value) {
            return amount != null && value != null && amount.compareTo(signed ? value : value.abs()) == 0;
        }
    }

    private final List<Term> terms;

    private BookingFilter(List<Term> terms) { this.terms = terms; }

    static BookingFilter of(String query) {
        var terms = WHITESPACE.splitAsStream(query).filter(s -> !s.isEmpty()).map(Term::new).toList();
        return terms.isEmpty() ? null : new BookingFilter(terms);
    }

    private static BigDecimal parseAmount(String token) {
        var matcher = AMOUNT.matcher(token);
        return matcher.matches() ? new BigDecimal(matcher.group(1).replace(',', '.')) : null;
    }

    @Override public boolean include(Entry<? extends EntriesTable, ? extends Integer> row) {
        var model = row.getModel();
        Movement movement = model.rows.get(row.getIdentifier());
        for (Term term : terms) {
            boolean matched = false;
            for (int c = 0; c < row.getValueCount() && !matched; c++) {
                Object value = row.getValue(c);
                if (value == null) continue;
                if (model.isAmountColumn(c)) {
                    if (term.amount() == null) continue;
                    BigDecimal amount;
                    if (movement instanceof Transfer transfer) amount = transfer.amount();
                    else {
                        try { amount = new BigDecimal(value.toString()); }
                        catch (NumberFormatException ex) { continue; }
                    }
                    matched = term.matchesAmount(amount);
                } else matched = value.toString().toLowerCase(Locale.ROOT).contains(term.text());
            }
            if (!matched) return false;
        }
        return true;
    }
}
