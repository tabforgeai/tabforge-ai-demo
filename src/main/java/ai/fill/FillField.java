package ai.fill;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Ties one property of an extracted document to one field of a JSF form, so a dropped file can fill
 * the form the user is looking at.
 *
 * <h2>The scenario this exists for</h2>
 * <p>Marko opens <i>Nova ponuda</i>, the dialog is empty, and he drops {@code ponuda-tehnika.pdf}
 * onto it — a quote a customer e-mailed him:</p>
 *
 * <pre>
 *   PONUDA br. P-2026-0412
 *   Kupac: Tehnika d.o.o., Novi Sad, PIB 102345678
 *   Datum: 15.03.2026
 *   Vazi do: 14.04.2026
 *   Ukupno: 1.410,00 EUR
 * </pre>
 *
 * <p>The form wants a {@code Long} customer id, two {@code LocalDate}s and a currency from a fixed
 * list. The document has a company name and dates written the way people write them. Closing that
 * gap is what this annotation is the first half of:</p>
 *
 * <pre>{@code
 * public class QuoteDraft {
 *
 *     @FillField(component = "customer", resolver = CustomerResolver.class)
 *     private String customerName;          // "Tehnika d.o.o., Novi Sad"
 *
 *     @FillField(component = "quoteDate")
 *     private LocalDate quoteDate;          // 2026-03-15
 *
 *     @FillField(component = "currency", oneOf = { "EUR", "RSD" })
 *     private String currency;              // EUR
 *
 *     @FillField(component = "note")
 *     private String note;                  // absent from this PDF -> stays null
 * }
 * }</pre>
 *
 * <p>The same class is still an ordinary {@code EasyAI.extract(QuoteDraft.class)} target. Filling is
 * not a rival of extraction, it is the stage after it, and these annotations are invisible to it.</p>
 *
 * <h2>Why the mapping is declared and never guessed</h2>
 * <p>Matching a value to a field by its label looks clever right up to the first form that has both
 * <i>Kupac</i> and <i>Kupac (fakturisanje)</i> — then it picks one of them, silently, and silently is
 * the worst way to be wrong. Matching by client id (<code>mainForm:quoteDlg:customer</code>) means
 * nothing to a model and breaks the moment somebody rearranges the component tree. One annotation
 * costs a single line and cannot guess.</p>
 *
 * <h2>Familiar analogy</h2>
 * <p>A translator who knows both languages but not the form still cannot file your tax return. This
 * annotation is the line on the form that says which answer belongs in which box — the translator
 * supplies the words, the form says where they go.</p>
 *
 * <h2>The two companions, and the rules they carry</h2>
 * <ul>
 *   <li>{@code FillResolver} turns a name into a key. "Tehnika d.o.o." must become {@code 4711},
 *       which is a database lookup and therefore ours to do, not the model's to invent. It has three
 *       outcomes — resolved, not found, ambiguous — and <b>none of them is "take the first hit"</b>.
 *       A field whose name cannot be resolved is left empty and the reason is shown.</li>
 *   <li>{@code FilledField} records where a value came from: not a confidence percentage, which we
 *       cannot honestly compute (the providers we support return no logprobs), but the exact text the
 *       value was read from — {@code "Datum: 15.03.2026"}. The field is marked in the UI and carries
 *       that text as a tooltip, and <b>the marker disappears the moment the user edits the field</b>,
 *       because from then on the value is theirs.</li>
 * </ul>
 *
 * <h2>What is deliberately not done</h2>
 * <p>A property the document does not mention stays {@code null} and is reported as skipped. The
 * assistant says <i>"Napomena was left empty — the document does not mention it"</i> rather than
 * writing a plausible note. A model that invents a delivery date because the form asks for one spends
 * all of its credibility at once and never gets it back.</p>
 *
 * <p><b>Status:</b> declaration only. Nothing reads this annotation yet; the reader arrives with
 * Phase 1. The full worked-through design lives in {@code roadmap/drop-to-fill-phase1.md}.</p>
 *
 * @author svetozar.radojcin
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.FIELD)
public @interface FillField {

    /**
     * The id of the JSF component this property fills — the plain id as written in the XHTML
     * ({@code "quoteDate"}), not the full client id. The resolver of the client id is the form, which
     * knows its own naming container; a hard-coded {@code mainForm:quoteDlg:quoteDate} would break on
     * the first time somebody moves the dialog.
     *
     * @return the component id
     */
    String component();

    /**
     * Turns the extracted text into the key the field actually stores, for a field backed by a code
     * list. Leave it unset when the extracted value is already what the field wants — a
     * {@code LocalDate} into a date picker needs no resolver.
     *
     * @return the resolver class, or {@code Void.class} when the extracted value needs no translation
     */
    Class<?> resolver() default Void.class;

    /**
     * The closed set of values this field accepts, for a fixed list that is not worth a database
     * lookup ({@code "EUR"}, {@code "RSD"}). A value outside the set is treated exactly like one the
     * resolver could not resolve: the field stays empty and the reason is shown.
     *
     * @return the allowed values, empty when the field is not a fixed list
     */
    String[] oneOf() default {};
}
