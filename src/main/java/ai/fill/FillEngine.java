package ai.fill;

import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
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
    public static String locate(String documentText, Object value) {
        if (documentText == null || documentText.isBlank()) {
            return UNLOCATED;
        }
        String line = bestLine(documentText, renderings(value));
        if (line != null) {
            return line;
        }

        // The value may have been assembled out of several lines, which is normal for a field that
        // gathers a table's rows or a paragraph's sentences. Then no single line holds it, and the
        // honest answer is not "I could not find it" but "here are the lines it was built from".
        List<String> parts = new ArrayList<>();
        for (String piece : String.valueOf(value).split(";|(?<=\\.)\\s+")) {
            String trimmed = piece.trim();
            if (trimmed.length() >= 8) {
                String found = bestLine(documentText, List.of(trimmed));
                if (found != null && !parts.contains(found)) {
                    parts.add(found);
                }
            }
        }
        if (parts.size() >= 2) {
            return "assembled from " + parts.size() + " lines of the document:\n"
                    + String.join("\n", parts);
        }
        return UNLOCATED;
    }

    /** Shown when a value cannot be traced back to the document's own words. */
    private static final String UNLOCATED =
            "value taken from the document; the exact wording could not be located";

    /**
     * The line of the document that best shows where a value came from.
     *
     * <h2>Why the first matching line is the wrong answer</h2>
     *
     * <p>Measured on the Serbian invoice: the field {@code currency} holds {@code RSD}, and the
     * first line containing {@code RSD} is a table row —</p>
     *
     * <pre>Dizajn web sajta  1 kom  1.500,00 RSD  1.500,00 RSD</pre>
     *
     * <p>which is true but useless; the user hovers a currency dropdown and is shown a line item.
     * Among all the lines that contain the value, the <b>shortest</b> is the one where it carries
     * the most weight — here {@code Ukupno: 3.500,00 RSD}. A three-letter value appears all over a
     * document; a line that is almost nothing but that value is where it is actually being said.</p>
     *
     * <h2>Familiar analogy</h2>
     *
     * <p>Asked where a quote comes from, you cite the sentence, not the chapter that contains it.</p>
     *
     * @param documentText the whole document
     * @param renderings   the spellings to look for, tried in order
     * @return the shortest line containing the first rendering that occurs at all, or {@code null}
     */
    private static String bestLine(String documentText, List<String> renderings) {
        for (String rendering : renderings) {
            if (rendering == null || rendering.isBlank()) {
                continue;
            }
            String shortest = null;
            for (String line : documentText.split("\\R")) {
                if (line.contains(rendering)
                        && (shortest == null || line.trim().length() < shortest.length())) {
                    shortest = line.trim();
                }
            }
            if (shortest != null) {
                return shortest;
            }
        }
        return null;
    }

    /** The spellings a value may have had in the document before extraction normalised it. */
    /**
     * Every spelling of a value that a document might plausibly use, so the line it came from can
     * be found and shown to the user.
     *
     * <h2>Why this method decides whether the feature is trustworthy</h2>
     * <p>A field the engine filled wears an amber bar meaning "a machine put this here, check it",
     * and the tooltip is <em>how</em> it is checked: it shows the line of the document the value
     * was read from. {@link #locate(String, Object)} finds that line by searching for the value.
     * But it holds a {@code LocalDate} of {@code 2026-12-25} while the page says
     * {@code 25.12.2026.}, and a {@code BigDecimal} of {@code 3500.0} while the page says
     * {@code 3.500,00}. Searched in its Java spelling alone, neither is ever found.</p>
     *
     * <p>Measured on the Serbian invoice {@code faktura_djordjevic.docx}: all eight fields were
     * filled correctly, and <b>five of eight tooltips said nothing</b>. Extraction was never the
     * problem - the means of checking it was. So the fix belongs here, in how a value is spelled
     * for the search, and not in the model or the prompt.</p>
     *
     * <h2>Familiar analogy</h2>
     * <p>Looking for a colleague named Đorđe in a building directory. He is listed as "Djordje",
     * "G. Đorđević" and "Đ. Đorđević", and searching only for "Đorđe" finds none of them. You do
     * not change his name; you try the spellings the directory is likely to use.</p>
     *
     * @param value the value a field was filled with
     * @return the spellings to search for, most exact first
     */
    private static List<String> renderings(Object value) {
        List<String> forms = new ArrayList<>();
        forms.add(String.valueOf(value));

        if (value instanceof BigDecimal amount) {
            forms.add(amount.toPlainString());
            // setScale(2, UNNECESSARY) throws when the value already has more than two decimals,
            // and that exception would travel up through fill() and lose the whole document. Adding
            // decimals is always exact, so the guard is the scale itself, not a rounding mode.
            if (amount.scale() <= 2) {
                forms.add(amount.setScale(2, java.math.RoundingMode.UNNECESSARY).toPlainString());
            }
            forms.add(String.format(Locale.US, "%,.2f", amount));        // 3,500.00
            forms.add(String.format(Locale.GERMANY, "%,.2f", amount));   // 3.500,00
            forms.add(String.format(Locale.GERMANY, "%.2f", amount));    // 3500,00
        }

        if (value instanceof LocalDate date) {
            // 25.12.2026. - Serbian writing puts a full stop after the year, so the dotted form is
            // tried both ways. The padded form is listed before the short one because a document
            // that writes 05.03.2026 would also match "5.3.2026" nowhere, while the reverse holds.
            forms.add(date.format(DateTimeFormatter.ofPattern("dd.MM.yyyy.")));
            forms.add(date.format(DateTimeFormatter.ofPattern("dd.MM.yyyy")));
            forms.add(date.format(DateTimeFormatter.ofPattern("d.M.yyyy.")));
            forms.add(date.format(DateTimeFormatter.ofPattern("d.M.yyyy")));
            forms.add(date.format(DateTimeFormatter.ofPattern("dd/MM/yyyy")));
            forms.add(date.format(DateTimeFormatter.ofPattern("MM/dd/yyyy")));
            forms.add(date.format(DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.US)));
        }
        return forms;
    }
}
