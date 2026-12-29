package ai.fill;

import dyntabs.ai.fill.FillField;
import dyntabs.ai.fill.FillEngine;

/**
 * <h2>ProductDraft — the second form, and the point of it</h2>
 *
 * <p>{@link InvoiceDraft} proved that a document can fill a form. It did not prove that
 * {@link FillEngine} sits at the right level of abstraction, because the engine and the invoice
 * were designed together: of course they fit. The rule written down in
 * {@code roadmap/drop-to-fill-phase1.md} is that a piece earns its way into the library once it has
 * filled <b>a second form the first did not anticipate</b>.</p>
 *
 * <p>This is that second form — the product dialog that the CRUD demo has had all along, whose
 * component ids ({@code name}, {@code description}, {@code category}, {@code price},
 * {@code quantity}) were written long before any of this existed.</p>
 *
 * <h2>Why the types here are deliberately awkward</h2>
 *
 * <p>{@code model.Product} declares {@code double price} and {@code int quantity}, and this draft
 * matches it rather than quietly switching to {@code BigDecimal} and {@code Integer}. A developer
 * holding that form would write exactly this. If it breaks, the engine has a gap, and a gap found
 * on the second form is the whole reason for having a second form:</p>
 *
 * <ul>
 *   <li>a primitive <b>cannot be null</b>, so a document that never mentions a quantity leaves
 *       {@code 0} behind - and {@code 0} looks exactly like a value the document stated;</li>
 *   <li>{@code FillEngine.renderings} special-cases {@code BigDecimal} and nothing else, so the
 *       provenance tooltip on a {@code double} price has nothing European to match.</li>
 * </ul>
 *
 * <h2>Familiar analogy</h2>
 *
 * <p>A form you designed yourself always fits the pen you designed with it. You learn what the pen
 * is actually like the first time someone fills in a form you did not design.</p>
 *
 * @see InvoiceDraft
 * @see FillEngine
 */
public class ProductDraft {

    /** What the product is called, e.g. {@code "SoundMax Pro X2"}. */
    @FillField(component = "name")
    private String name;

    /** The prose description of the product. */
    @FillField(component = "description")
    private String description;

    /**
     * Which of the four categories the product belongs to.
     *
     * <p>The values are the ones the radio group offers. A document is free to say
     * {@code "Elektronika"} or {@code "consumer electronics"}; {@code oneOf} is what pins the answer
     * to something the form can actually hold.</p>
     */
    @FillField(component = "category")
    private ProductCategory category;

    /** The unit price. A {@code double} because {@code model.Product} says so. */
    @FillField(component = "price")
    private Double price;

    /** How many are in stock. An {@code int} because {@code model.Product} says so. */
    @FillField(component = "quantity")
    private Integer quantity;

    /** @return the product name */
    public String getName() { return name; }

    /** @param name the product name */
    public void setName(String name) { this.name = name; }

    /** @return the prose description */
    public String getDescription() { return description; }

    /** @param description the prose description */
    public void setDescription(String description) { this.description = description; }

    /** @return the category, one of the four the form offers */
    public ProductCategory getCategory() { return category; }

    /** @param category the category */
    public void setCategory(ProductCategory category) { this.category = category; }

    /** @return the unit price */
    public Double getPrice() { return price; }

    /** @param price the unit price */
    public void setPrice(Double price) { this.price = price; }

    /** @return how many are in stock */
    public Integer getQuantity() { return quantity; }

    /** @param quantity how many are in stock */
    public void setQuantity(Integer quantity) { this.quantity = quantity; }
}
