package ai.fill;

import dyntabs.ai.fill.FillField;

/**
 * <h2>ProductCategory — the four categories the product form actually offers</h2>
 *
 * <p>These are the {@code itemValue}s of the radio group in {@code dialog_content.xhtml}, named
 * here so that a document can be matched against them.</p>
 *
 * <h2>Why an enum and not {@code @FillField(oneOf = ...)}</h2>
 *
 * <p>Measured on a Serbian supplier offer. With {@code oneOf}, the model returned the document's
 * own word and the field was then thrown away:</p>
 *
 * <pre>category was left empty - "Elektronika" is not one of Accessories, Clothing, Electronics, Fitness</pre>
 *
 * <p>Honest, but a person would have mapped Elektronika to Electronics without pausing. The cause
 * is that {@code oneOf} is a <b>filter applied after the answer comes back</b> - the model was
 * never told what the form can hold. An enum is not a filter: {@code SchemaDescriber} prints its
 * constants into the skeleton the model is given, so the allowed values are part of the question.</p>
 *
 * <p>The rule that follows: when a field may only hold a known set of values, say so in the
 * <em>type</em>, where the extraction can see it, rather than in an annotation that only the
 * engine can see.</p>
 *
 * <h2>Familiar analogy</h2>
 *
 * <p>Asking someone to name a colour and then rejecting every answer that is not one of four
 * paint-chart names, instead of handing them the paint chart first.</p>
 */
public enum ProductCategory {

    /** Bags, cases, cables and the like. */
    ACCESSORIES("Accessories"),

    /** Anything worn. */
    CLOTHING("Clothing"),

    /** Devices, audio, computing. */
    ELECTRONICS("Electronics"),

    /** Sports and exercise equipment. */
    FITNESS("Fitness");

    private final String formValue;

    ProductCategory(String formValue) {
        this.formValue = formValue;
    }

    /**
     * The exact string the radio group binds, so the form receives what it already understands.
     *
     * @return e.g. {@code "Electronics"}
     */
    public String formValue() {
        return formValue;
    }
}
