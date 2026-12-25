package ai.fill;

import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Any;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;

/**
 * Turns an extracted document object into the list of form fields to fill, and the list to leave
 * alone with a reason.
 *
 * <h2>Where this sits</h2>
 * <pre>
 *   PDF --Tika--&gt; text --extract()--&gt; InvoiceDraft --THIS CLASS--&gt; FillResult --SSE--&gt; the form
 * </pre>
 *
 * <p>Everything upstream is the model's work; everything downstream is the browser's. This class is
 * the only place that decides <b>whether a value is allowed to reach a form field at all</b>, which
 * is why all three of the project's filling rules live here and nowhere else.</p>
 *
 * <h2>The three rules, as the code applies them</h2>
 * <ol>
 *   <li><b>A property the document did not mention is skipped.</b> {@code null} or blank means the
 *       document was silent, and silence is reported, never filled in. Nothing is inferred because a
 *       form happens to have a slot for it.</li>
 *   <li><b>A value outside a declared list is refused.</b> {@code @FillField(oneOf = {"USD", "EUR",
 *       "RSD"})} and the model produced "dollars"? The field stays empty and says so. A fixed list is
 *       a promise the form makes to its own converter.</li>
 *   <li><b>A name is resolved by our code, and only an unambiguous answer fills the field.</b>
 *       {@link Resolution.Outcome#NOT_FOUND} and {@link Resolution.Outcome#AMBIGUOUS} both leave the field
 *       empty with the resolver's own sentence attached.</li>
 * </ol>
 *
 * <h2>Where {@code sourceText} comes from, and when it honestly cannot</h2>
 * <p>Extraction returns values, not provenance — the model is not asked where it read each one,
 * because an answer to that question is as inventable as any other. Instead this class <b>looks the
 * value up in the document text itself</b> and reports the line it found it on.</p>
 *
 * <p>That works whenever the value survives into the text unchanged: {@code 0000001},
 * {@code 2026-12-25}, {@code USD}. It fails for a value the extraction reformatted — the document
 * says {@code $1,500.00} and the object holds {@code 1500.0}. A few renderings are tried
 * ({@code 1500.0}, {@code 1500.00}, {@code 1,500.00}), and when none is found the tooltip says so
 * plainly:</p>
 *
 * <pre>   value taken from the document; the exact wording could not be located</pre>
 *
 * <p><b>It never invents a snippet.</b> A tooltip whose only job is to be checkable becomes worse
 * than nothing the first time it shows a line the document does not contain.</p>
 *
 * <h2>Familiar analogy</h2>
 * <p>A proof-reader marking up a translation: each sentence gets a margin note pointing at the line
 * of the original. Where the translator rephrased so heavily that no line matches, the note says
 * "rephrased" rather than pointing at a line that only looks close.</p>
 *
 * @author svetozar.radojcin
 * @see FillField
 * @see FillResult
 */
@ApplicationScoped
public class FillEngine {

    /** Creates the engine; CDI builds one per application. */
    public FillEngine() {
    }

    /** Used to obtain the resolver bean a {@link FillField#resolver()} names. */
    @Inject
    @Any
    private Instance<Object> beans;

    /**
     * Decides, property by property, what the form may be given.
     *
     * @param draft        the object {@code EasyAI.extract(...)} produced, carrying
     *                     {@link FillField} annotations
     * @param documentText the document's plain text, the same text extraction was run on; used only
     *                     to locate the wording behind each value
     * @return what to fill and what was deliberately left alone
     */
    public FillResult fill(Object draft, String documentText) {
        List<FilledField> filled = new ArrayList<>();
        List<SkippedField> skipped = new ArrayList<>();

        for (Field property : draft.getClass().getDeclaredFields()) {
            FillField mapping = property.getAnnotation(FillField.class);
            if (mapping == null) {
                continue;
            }
            consider(draft, property, mapping, documentText, filled, skipped);
        }
        return new FillResult(filled, skipped);
    }

    /** Applies the three rules to one property. */
    private void consider(Object draft, Field property, FillField mapping, String documentText,
                          List<FilledField> filled, List<SkippedField> skipped) {

        Object value = read(draft, property);
        String component = mapping.component();

        // Rule 1 - the document said nothing.
        if (value == null || String.valueOf(value).isBlank()) {
            skipped.add(new SkippedField(component, "the document does not mention it"));
            return;
        }

        // Rule 2 - a value outside a declared list is not a value.
        String[] allowed = mapping.oneOf();
        if (allowed.length > 0 && Arrays.stream(allowed).noneMatch(value::equals)) {
            skipped.add(new SkippedField(component,
                    "\"" + value + "\" is not one of " + String.join(", ", allowed)));
            return;
        }

        // Rule 3 - a name becomes a key only when exactly one thing matches.
        if (mapping.resolver() != Void.class) {
            Resolution<?> resolution = resolverFor(mapping.resolver()).resolve(String.valueOf(value));
            if (!resolution.isResolved()) {
                skipped.add(new SkippedField(component,
                        resolution.reason().orElse("could not be resolved")));
                return;
            }
            filled.add(new FilledField(component, resolution.value().orElseThrow(),
                    locate(documentText, value)));
            return;
        }

        filled.add(new FilledField(component, value, locate(documentText, value)));
    }

    /** Reads a private property without requiring a getter naming convention. */
    private static Object read(Object draft, Field property) {
        try {
            property.setAccessible(true);
            return property.get(draft);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(
                    "cannot read " + property.getName() + " of " + draft.getClass().getName(), e);
        }
    }

    /**
     * Obtains the resolver bean the annotation names.
     *
     * <p>Deliberately {@code protected} rather than {@code private}: it is the one line of this class
     * that needs a running container, so overriding it is how the engine's rules can be exercised
     * without deploying. That is a testing seam and is not pretended to be anything else.</p>
     *
     * @param resolverClass the class named by {@link FillField#resolver()}
     * @return the resolver bean
     * @throws IllegalStateException when no such bean exists
     */
    @SuppressWarnings("unchecked")
    protected FillResolver<Object> resolverFor(Class<?> resolverClass) {
        Instance<?> candidate = beans.select(resolverClass);
        if (candidate.isUnsatisfied()) {
            throw new IllegalStateException("no CDI bean of type " + resolverClass.getName()
                    + "; a @FillField resolver must be a bean");
        }
        return (FillResolver<Object>) candidate.get();
    }

    /**
     * Finds the line of the document a value was read from.
     *
     * @param documentText the document's plain text
     * @param value        the extracted value
     * @return the containing line, trimmed, or an honest admission that it was not found
     */
    static String locate(String documentText, Object value) {
        if (documentText == null || documentText.isBlank()) {
            return "value taken from the document; the exact wording could not be located";
        }
        for (String rendering : renderings(value)) {
            for (String line : documentText.split("\\R")) {
                if (line.contains(rendering)) {
                    return line.trim();
                }
            }
        }
        return "value taken from the document; the exact wording could not be located";
    }

    /** The spellings a value may have had in the document before extraction normalised it. */
    private static List<String> renderings(Object value) {
        List<String> forms = new ArrayList<>();
        forms.add(String.valueOf(value));

        if (value instanceof BigDecimal amount) {
            forms.add(amount.toPlainString());
            forms.add(amount.setScale(2, java.math.RoundingMode.UNNECESSARY).toPlainString());
            forms.add(String.format(Locale.US, "%,.2f", amount));
        }
        return forms;
    }
}
