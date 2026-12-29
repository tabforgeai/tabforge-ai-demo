package ai.fill;

import dyntabs.ai.fill.FillField;
import dyntabs.ai.fill.FillEngine;

import java.math.BigDecimal;

/**
 * <h2>LineItem — one row of an invoice, as the model read it</h2>
 *
 * <p>Taken verbatim from the document and not yet trusted: a row the user has not looked at is a
 * claim, not a fact. {@code OrdersBean} turns these into the editable rows of the table and keeps
 * a note of which line of the document each one came from.</p>
 *
 * <h2>Why this carries no {@code @FillField}</h2>
 *
 * <p>{@link FillField} binds one value to one component, because {@link FillEngine} makes one
 * decision per annotated field: fill it, or say why not. A table is not one decision — it is as
 * many as the document has rows, and the user can add and delete them afterwards. Forcing it
 * through the same annotation would mean inventing component ids that do not exist until the table
 * is rendered. So the scalar fields stay the engine's business, and the rows are explicitly the
 * bean's.</p>
 *
 * <h2>Why every number is a {@link BigDecimal}, including the quantity</h2>
 *
 * <p>Quantities are not always whole: {@code 2,5 h} of consulting and {@code 0,75 kg} are ordinary
 * invoice rows. A {@code double} would be the usual reflex and the usual mistake — money multiplied
 * by a binary fraction does not add up to what the invoice says.</p>
 *
 * <h2>Familiar analogy</h2>
 *
 * <p>A till receipt someone read out to you over the phone. You write down each line as you hear
 * it, and only then check whether the lines add up to the total they also read out.</p>
 *
 * @param description what was sold, in the document's own words, e.g. {@code "Dizajn web sajta"}
 * @param quantity    how many, e.g. {@code 1}; may be {@code null} when the row does not say
 * @param unit        the unit as written, e.g. {@code "kom"}, {@code "h"}; may be {@code null}
 * @param unitPrice   the price of one, e.g. {@code 1500.00}; may be {@code null}
 * @param lineTotal   what the row comes to, e.g. {@code 1500.00}; may be {@code null}
 */
public record LineItem(String description, BigDecimal quantity, String unit,
                       BigDecimal unitPrice, BigDecimal lineTotal) {
}
