package ai.fill;

import dyntabs.ai.fill.FillResult;

import java.util.List;

/**
 * What the browser receives after a document is dropped on a form.
 *
 * <h2>Why the values are Strings here and objects everywhere else</h2>
 * <p>Inside the server a filled value is a {@code LocalDate}, a {@code BigDecimal} or a resolved
 * {@code Long}, because that is what the form field and its converter deal in. By the time it
 * crosses to the browser it has to be text, and <b>the server decides what that text is</b> rather
 * than leaving it to whatever a JSON library happens to do with a date on a given day.</p>
 *
 * <p>One translation, in one place, written down. The alternative is a value that renders as
 * {@code "2026-12-25"} in one release and {@code {"year":2026,...}} in the next, and a date picker
 * that quietly stops being filled.</p>
 *
 * <h2>The shape, for the listener on the other side</h2>
 * <pre>{@code
 * {
 *   "document": "invoice_0000001.pdf",
 *   "summary":  "Filled 7 of 8 fields from invoice_0000001.pdf.\nnote was left empty - ...",
 *   "filled":  [ { "componentId": "customer", "value": "4711", "sourceText": "Test Client" } ],
 *   "skipped": [ { "componentId": "note", "reason": "the document does not mention it" } ]
 * }
 * }</pre>
 *
 * <p>{@code summary} is carried even though the browser could assemble it from the two lists,
 * because assembling it is where a caller drops the inconvenient half. The sentence arrives
 * finished.</p>
 *
 * @param document the file name the user dropped
 * @param summary  the sentence to show in the chat panel, skipped fields included
 * @param filled   the fields to set, in the order they were considered
 * @param skipped  the fields deliberately left alone, each with its reason
 * @author svetozar.radojcin
 * @see FillResult
 */
public record FillResponse(String document, String summary, List<Filled> filled,
                           List<Skipped> skipped) {

    /**
     * One field to set.
     *
     * @param componentId the plain JSF component id, e.g. {@code "issueDate"}
     * @param value       the value as text, ready to put in the input
     * @param sourceText  the document wording it came from, for the tooltip
     */
    public record Filled(String componentId, String value, String sourceText) {
    }

    /**
     * One field left alone.
     *
     * @param componentId the plain JSF component id, e.g. {@code "note"}
     * @param reason      why, in a sentence written for the user
     */
    public record Skipped(String componentId, String reason) {
    }

    /**
     * Converts an engine result into what the browser is sent.
     *
     * @param result       what the engine decided
     * @param documentName the file the user dropped
     * @return the response, with every value already turned into text
     */
    public static FillResponse of(FillResult result, String documentName) {
        return new FillResponse(
                documentName,
                result.summary(documentName),
                result.filled().stream()
                        .map(f -> new Filled(f.componentId(), String.valueOf(f.value()),
                                f.sourceText()))
                        .toList(),
                result.skipped().stream()
                        .map(s -> new Skipped(s.componentId(), s.reason()))
                        .toList());
    }
}
