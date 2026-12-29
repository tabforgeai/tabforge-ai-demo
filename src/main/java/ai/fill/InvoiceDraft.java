package ai.fill;

import dyntabs.ai.fill.FillField;
import dyntabs.ai.fill.FillEngine;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * What one invoice document says, as a Java object — and where each value belongs on the form.
 *
 * <h2>One class, two jobs, deliberately</h2>
 * <p>This is an ordinary {@code EasyAI.extract(InvoiceDraft.class).from(document)} target: the model
 * reads the PDF and fills these properties. The {@link FillField} annotations add a second job on top
 * — which form field each property is destined for — and extraction neither sees nor cares about
 * them.</p>
 *
 * <p>That is the whole relationship between the two features: <b>filling is a stage after
 * extraction, not a rival to it.</b> Nothing here stops working if the filling half is removed.</p>
 *
 * <h2>The document this was shaped around</h2>
 * <p>{@code roadmap/invoice_0000001.pdf}, a real file, not an invented one:</p>
 *
 * <pre>
 *   Billed To      Date of Issue   Invoice Number   Amount Due (USD)
 *   Test Client    2026-12-25      0000001          $1,500.00
 *                  Due Date
 *                  2027-01-24
 *
 *   Description   Rate        Qty   Line Total
 *   laptop        $1,500.00   1     $1,500.00
 * </pre>
 *
 * <h2>Why the types are what they are</h2>
 * <ul>
 *   <li>{@link #invoiceNumber} is a <b>String</b>, and this is the single most important line in the
 *       class. The document says {@code 0000001}. Typed as a {@code Long} that silently becomes
 *       {@code 1} — a number that is arithmetically equal and administratively a different invoice.
 *       Identifiers are text that happens to look numeric.</li>
 *   <li>{@link #totalAmount} is a {@code BigDecimal}, never a {@code double}. It is money.</li>
 *   <li>{@link #billedTo} is a <b>name</b>, not an id. The form stores
 *       {@code 4711}; turning one into the other is {@link CustomerResolver}'s job, because it is a
 *       database lookup and a model asked for an id would invent a plausible one.</li>
 *   <li>{@link #currency} never appears on its own in the document — only inside the heading
 *       {@code Amount Due (USD)}. Whether the model finds it there is a genuine test, which is why
 *       this property is in the first draft rather than a later one.</li>
 *   <li>{@link #note} is not in this document at all, and stays {@code null}. It is here precisely to
 *       prove that nothing is invented to fill a slot.</li>
 * </ul>
 *
 * <h2>Why this property is called {@code billedTo} and not {@code customerName}</h2>
 * <p>Because the name is part of the prompt. Measured, not supposed: with the property called
 * {@code customerName} the same invoice extracted twice gave "Test Client" on one run and
 * "Test's Company" — <b>the seller</b> — on the next. The document names two companies and the
 * property name did not say which one was wanted, so the model chose, differently each time. Renamed
 * to the document's own wording, it has been stable over five consecutive runs.</p>
 *
 * <p>There is no other lever: the library has no field-level description annotation, and extraction
 * builds its prompt from the class alone. <b>Where a document holds two plausible candidates, the
 * property name is what chooses between them</b> — so name it after the document, not after the
 * domain. {@code billedTo}, not {@code customerName}; {@code issueDate}, not {@code date}.</p>
 *
 * <h2>Familiar analogy</h2>
 * <p>A customs form and the parcel's own shipping label carry the same facts in different handwriting.
 * This class is the customs form: the fixed boxes, in the order the office needs them. The annotations
 * are the clerk's note saying which box of the office's own system each one is copied into.</p>
 *
 * @author svetozar.radojcin
 * @see FillField
 * @see CustomerResolver
 */
public class InvoiceDraft {

    @FillField(component = "customer", resolver = CustomerResolver.class)
    private String billedTo;

    @FillField(component = "invoiceNumber")
    private String invoiceNumber;

    @FillField(component = "issueDate")
    private LocalDate issueDate;

    @FillField(component = "dueDate")
    private LocalDate dueDate;

    @FillField(component = "currency", oneOf = { "USD", "EUR", "RSD" })
    private String currency;

    @FillField(component = "totalAmount")
    private BigDecimal totalAmount;

    @FillField(component = "description")
    private String description;

    @FillField(component = "note")
    private String note;

    /**
     * The invoice table, row by row, as the model read it.
     *
     * <p>Deliberately without a {@link FillField}: see {@link LineItem} for why a table is not one
     * decision and therefore not the engine's business. {@link FillEngine} skips any field that
     * carries no annotation, so this travels through untouched and {@code OrdersBean} reads it
     * straight off the draft.</p>
     */
    private java.util.List<LineItem> items;

    /** @return the customer the invoice is billed to, as written in the document: "Test Client" */
    public String getBilledTo() { return billedTo; }

    /** @param billedTo the billed-to name, exactly as the document writes it */
    public void setBilledTo(String billedTo) { this.billedTo = billedTo; }

    /** @return the invoice number including any leading zeros: "0000001" */
    public String getInvoiceNumber() { return invoiceNumber; }

    /** @param invoiceNumber the invoice number, as text */
    public void setInvoiceNumber(String invoiceNumber) { this.invoiceNumber = invoiceNumber; }

    /** @return the date of issue */
    public LocalDate getIssueDate() { return issueDate; }

    /** @param issueDate the date of issue */
    public void setIssueDate(LocalDate issueDate) { this.issueDate = issueDate; }

    /** @return the date payment is due */
    public LocalDate getDueDate() { return dueDate; }

    /** @param dueDate the date payment is due */
    public void setDueDate(LocalDate dueDate) { this.dueDate = dueDate; }

    /** @return the three-letter currency code, e.g. "USD" */
    public String getCurrency() { return currency; }

    /** @param currency the three-letter currency code */
    public void setCurrency(String currency) { this.currency = currency; }

    /** @return the amount due, with the currency symbol and thousands separator removed */
    public BigDecimal getTotalAmount() { return totalAmount; }

    /** @param totalAmount the amount due */
    public void setTotalAmount(BigDecimal totalAmount) { this.totalAmount = totalAmount; }

    /** @return what was invoiced, e.g. "laptop" */
    public String getDescription() { return description; }

    /** @param description what was invoiced */
    public void setDescription(String description) { this.description = description; }

    /** @return a free-text note, or {@code null} when the document has none */
    public String getNote() { return note; }

    /** @param note a free-text note */
    public void setNote(String note) { this.note = note; }

    /** @return the invoice rows the model read, possibly empty, possibly {@code null} */
    public java.util.List<LineItem> getItems() { return items; }

    /** @param items the invoice rows the model read */
    public void setItems(java.util.List<LineItem> items) { this.items = items; }

    @Override
    public String toString() {
        return "InvoiceDraft[billedTo=" + billedTo
                + ", invoiceNumber=" + invoiceNumber
                + ", issueDate=" + issueDate
                + ", dueDate=" + dueDate
                + ", currency=" + currency
                + ", totalAmount=" + totalAmount
                + ", description=" + description
                + ", note=" + note + "]";
    }
}
