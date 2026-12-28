package ai.fill;

import java.math.BigDecimal;

/**
 * <h2>InvoiceRow — one row of the table on screen, which the user may edit</h2>
 *
 * <p>{@link LineItem} is what the model read and is immutable, because a reading does not change.
 * This is what sits in the form, and it does change: the user retypes a price, fixes a quantity,
 * deletes a row the document should never have had. The two are deliberately different types.</p>
 *
 * <h2>Why it remembers where it came from</h2>
 *
 * <p>{@link #aiFilled} and {@link #sourceText} carry the same promise the scalar fields carry: an
 * amber bar means a machine put this here, and hovering shows the document's own line. The moment
 * the user edits the row, {@link #touched()} clears the mark - from then on the row is theirs, and
 * claiming otherwise would be a lie told by the user interface.</p>
 *
 * <h2>Familiar analogy</h2>
 *
 * <p>A draft someone else typed for you, in pencil. Anything you go over in pen is yours, and the
 * pencil marks stop being an excuse.</p>
 */
public class InvoiceRow {

    private String description;
    private BigDecimal quantity;
    private String unit;
    private BigDecimal unitPrice;
    private BigDecimal lineTotal;

    private boolean aiFilled;
    private String sourceText;

    /** Creates an empty row, for the user to type into. */
    public InvoiceRow() {
    }

    /**
     * Creates a row out of what the model read.
     *
     * @param item       the row as extracted
     * @param sourceText the line of the document it was read from, for the tooltip
     */
    public InvoiceRow(LineItem item, String sourceText) {
        this.description = item.description();
        this.quantity = item.quantity();
        this.unit = item.unit();
        this.unitPrice = item.unitPrice();
        this.lineTotal = item.lineTotal();
        this.aiFilled = true;
        this.sourceText = sourceText;
    }

    /**
     * Gives up the claim that a machine filled this row.
     *
     * <p>Called from the setters rather than from the page, so a row cannot be edited while keeping
     * its mark by going round the back - but only when the value <em>really</em> changed. That
     * condition is not a nicety: JSF calls every setter of every bound row on a form submit, not
     * just the cell the user typed in, so clearing unconditionally would wipe the marks off the
     * whole table the first time anything was submitted.</p>
     */
    public void touched() {
        aiFilled = false;
        sourceText = null;
    }

    /**
     * Whether a setter is being handed something genuinely different.
     *
     * <p>{@code BigDecimal} is compared with {@code compareTo} and not {@code equals}, because
     * {@code 1500} and {@code 1500.00} are the same amount of money and differ only in scale -
     * {@code equals} says they are different and would clear the mark on a value nobody touched.</p>
     *
     * @param was what the field holds
     * @param now what is being set
     * @return {@code true} when the value is actually different
     */
    private static boolean changed(Object was, Object now) {
        if (was instanceof BigDecimal a && now instanceof BigDecimal b) {
            return a.compareTo(b) != 0;
        }
        return !java.util.Objects.equals(was, now);
    }

    /**
     * What this row comes to, preferring what the document stated over what arithmetic suggests.
     *
     * <p>A document may round a row differently from {@code quantity * unitPrice} - the stated
     * figure is what the invoice is actually asking to be paid, so it wins. Only when the row does
     * not state a total is one worked out.</p>
     *
     * @return the row's total, or {@code null} when there is nothing to go on
     */
    public BigDecimal effectiveTotal() {
        if (lineTotal != null) {
            return lineTotal;
        }
        if (quantity != null && unitPrice != null) {
            return quantity.multiply(unitPrice);
        }
        return null;
    }

    /** @return what was sold, in the document's words */
    public String getDescription() { return description; }

    /** @param description what was sold */
    public void setDescription(String description) { if (changed(this.description, description)) { touched(); } this.description = description; }

    /** @return how many */
    public BigDecimal getQuantity() { return quantity; }

    /** @param quantity how many */
    public void setQuantity(BigDecimal quantity) {
        if (changed(this.quantity, quantity)) {
            touched();
            this.quantity = quantity;
            recomputeLineTotal();
        } else {
            this.quantity = quantity;
        }
    }

    /** @return the unit as written, e.g. {@code "kom"} */
    public String getUnit() { return unit; }

    /** @param unit the unit as written */
    public void setUnit(String unit) { if (changed(this.unit, unit)) { touched(); } this.unit = unit; }

    /** @return the price of one */
    public BigDecimal getUnitPrice() { return unitPrice; }

    /** @param unitPrice the price of one */
    public void setUnitPrice(BigDecimal unitPrice) {
        if (changed(this.unitPrice, unitPrice)) {
            touched();
            this.unitPrice = unitPrice;
            recomputeLineTotal();
        } else {
            this.unitPrice = unitPrice;
        }
    }

    /**
     * Works the row's total out again after the user changed the quantity or the unit price.
     *
     * <h2>Why the document's figure stops winning here</h2>
     *
     * <p>{@link #effectiveTotal()} prefers the total the document stated, because a document may
     * round a row differently from {@code quantity * unitPrice} and what it asks to be paid is what
     * it asks to be paid. That holds right up until the user edits the quantity or the price -
     * after which the stated figure describes a row that no longer exists. Leaving it would show
     * {@code 1 kom x 1.400,00 = 1.500,00} on the screen and defend it.</p>
     *
     * <p>Nothing happens unless both numbers are known: a row with a price and no quantity still
     * keeps whatever total it had.</p>
     */
    private void recomputeLineTotal() {
        if (quantity != null && unitPrice != null) {
            lineTotal = quantity.multiply(unitPrice);
        }
    }

    /** @return what the row comes to, as stated */
    public BigDecimal getLineTotal() { return lineTotal; }

    /** @param lineTotal what the row comes to */
    public void setLineTotal(BigDecimal lineTotal) { if (changed(this.lineTotal, lineTotal)) { touched(); } this.lineTotal = lineTotal; }

    /** @return whether this row is still exactly as the machine read it */
    public boolean isAiFilled() { return aiFilled; }

    /** @return the line of the document this row was read from, or {@code null} */
    public String getSourceText() { return sourceText; }
}
