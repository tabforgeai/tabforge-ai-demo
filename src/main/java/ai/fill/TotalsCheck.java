package ai.fill;

import java.math.BigDecimal;
import java.util.List;

/**
 * <h2>TotalsCheck — do the rows add up to the total the invoice states?</h2>
 *
 * <p>An invoice says the same number twice: once as the sum of its rows, and once as the total at
 * the bottom. Reading both and comparing them costs nothing and catches two quite different kinds
 * of trouble - a model that misread a figure, and a document whose own arithmetic is wrong.</p>
 *
 * <h2>Worked example, on the sample invoice</h2>
 *
 * <pre>
 * Dizajn web sajta    1 kom   1.500,00 RSD
 * Izrada aplikacije   1 kom   2.000,00 RSD
 * Ukupno:                     3.500,00 RSD
 *
 * sum of rows  = 3500.00
 * stated total = 3500.00   -&gt; agree, nothing is said
 * </pre>
 *
 * <p>Change the first row to {@code 1.400,00} and the user is told:</p>
 *
 * <pre>The rows add up to 3400.00, but the invoice states 3500.00 - a difference of 100.00.</pre>
 *
 * <h2>No model is involved, on purpose</h2>
 *
 * <p>This is arithmetic. A language model is for reading the document, not for deciding whether two
 * numbers are equal — asking one to check a sum would make a reliable answer unreliable, and would
 * cost a network call to do it.</p>
 *
 * <h2>Familiar analogy</h2>
 *
 * <p>Adding up a restaurant bill yourself before paying it. You are not accusing anyone; you are
 * using the fact that the paper gives you the same number twice.</p>
 *
 * @param sumOfRows   what the rows come to, or {@code null} when no row carries a figure
 * @param statedTotal what the document says the total is, or {@code null} when it does not say
 * @param agree       whether the two are the same amount
 */
public record TotalsCheck(BigDecimal sumOfRows, BigDecimal statedTotal, boolean agree) {

    /**
     * Adds up the rows and compares them with the stated total.
     *
     * @param rows        the rows on screen, which may be empty
     * @param statedTotal the total read off the document, which may be {@code null}
     * @return the comparison; {@link #agree()} is {@code true} whenever there is nothing to
     *         disagree about, so silence is the default
     */
    public static TotalsCheck of(List<InvoiceRow> rows, BigDecimal statedTotal) {
        BigDecimal sum = null;
        if (rows != null) {
            for (InvoiceRow row : rows) {
                BigDecimal rowTotal = row.effectiveTotal();
                if (rowTotal != null) {
                    sum = sum == null ? rowTotal : sum.add(rowTotal);
                }
            }
        }
        if (sum == null || statedTotal == null) {
            return new TotalsCheck(sum, statedTotal, true);
        }
        // compareTo, not equals: 3500 and 3500.00 are the same money at different scales, and
        // equals would report a mismatch on every invoice that writes its total without decimals.
        return new TotalsCheck(sum, statedTotal, sum.compareTo(statedTotal) == 0);
    }

    /**
     * What to show the user, if anything.
     *
     * @return the sentence to display, or {@code null} when the figures agree and nothing needs
     *         saying
     */
    public String message() {
        if (agree || sumOfRows == null || statedTotal == null) {
            return null;
        }
        return "The rows add up to " + sumOfRows.toPlainString()
                + ", but the invoice states " + statedTotal.toPlainString()
                + " - a difference of " + sumOfRows.subtract(statedTotal).abs().toPlainString()
                + ". Check the rows before saving.";
    }
}
