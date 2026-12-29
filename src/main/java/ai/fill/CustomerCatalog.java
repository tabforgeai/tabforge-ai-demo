package ai.fill;

import dyntabs.ai.fill.Resolution;

import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

import jakarta.enterprise.context.ApplicationScoped;

/**
 * The demo's customers, in place of the database a real application would query.
 *
 * <h2>Why these five names and not five random ones</h2>
 * <p>They are chosen so every branch of {@link Resolution} can be demonstrated on demand, rather
 * than waited for:</p>
 *
 * <table>
 *   <caption>What each entry is here to prove</caption>
 *   <tr><th>Name</th><th>Id</th><th>Demonstrates</th></tr>
 *   <tr><td>Test Client</td><td>4711</td><td>{@code of(...)} â our test invoice fills the field</td></tr>
 *   <tr><td>Acme Corp</td><td>1001</td><td rowspan="2">{@code ambiguous(...)} â a document saying
 *       only "Acme" matches two of these, and the user chooses</td></tr>
 *   <tr><td>Acme Corporation</td><td>1002</td></tr>
 *   <tr><td>Globex LLC</td><td>1003</td><td>an ordinary single match</td></tr>
 *   <tr><td>Initech</td><td>1004</td><td>{@code notFound(...)} for anything not in this list</td></tr>
 * </table>
 *
 * <p>Acme Corp, Globex LLC and Initech are the same customers the order catalogue already uses, so
 * the invoice story and the order story describe one company and not two parallel worlds.</p>
 *
 * <h2>Familiar analogy</h2>
 * <p>A receptionist's list of tenants. "Acme Corp" and "Acme Corporation" on the same list is not
 * untidy data to be cleaned up â it is the normal state of every customer list anyone has ever
 * maintained, and software that assumes otherwise meets reality on its first day.</p>
 *
 * @author svetozar.radojcin
 * @see CustomerResolver
 */
@ApplicationScoped
public class CustomerCatalog {

    /** Creates the catalogue; CDI builds one per application. */
    public CustomerCatalog() {
    }

    /**
     * One customer: the id a form field stores, and the name a human reads.
     *
     * @param id   the key the {@code selectOneMenu} holds, e.g. {@code 4711}
     * @param name the display name, e.g. {@code "Test Client"}
     */
    public record Customer(Long id, String name) {
    }

    private static final List<Customer> CUSTOMERS = List.of(
            new Customer(4711L, "Test Client"),
            new Customer(4712L, "Đorđević Trgovina d.o.o."),
            new Customer(1001L, "Acme Corp"),
            new Customer(1002L, "Acme Corporation"),
            new Customer(1003L, "Globex LLC"),
            new Customer(1004L, "Initech"));

    /**
     * Every customer, for the form's dropdown.
     *
     * @return the catalogue, unmodifiable
     */
    public List<Customer> findAll() {
        return CUSTOMERS;
    }

    /**
     * Finds customers whose name resembles the text a document used.
     *
     * <p>The matching is deliberately crude and deliberately <b>symmetric</b>: a hit counts when
     * either name contains the other, after both are lower-cased and stripped of the decorations
     * companies write differently every time â {@code d.o.o.}, {@code LLC}, {@code Corp}, commas and
     * full stops. That is what makes "Acme" match both Acme entries instead of neither.</p>
     *
     * <p>It is not fuzzy matching and makes no attempt to be. A real application would use its
     * database's own collation, a tax number, or both â and would still have to answer the same three
     * questions this method's caller answers.</p>
     *
     * @param fromDocument the text as the document wrote it, e.g. {@code "Test Client"}
     * @return every customer that resembles it; empty when none does
     */
    public List<Customer> findByNameLike(String fromDocument) {
        String needle = normalise(fromDocument);
        if (needle.isEmpty()) {
            return List.of();
        }

        // An exact match wins outright. Without this rule "Acme Corp" - which IS one customer's
        // full name - comes back ambiguous, because normalising strips "Corp" and "Corporation"
        // alike and both entries collapse to "acme". Formally that is two matches; to the person
        // who wrote the full name correctly it is software being obtuse.
        List<Customer> exact = CUSTOMERS.stream()
                .filter(c -> normalise(c.name()).equals(needle))
                .collect(Collectors.toList());
        if (exact.size() == 1) {
            return exact;
        }

        return CUSTOMERS.stream()
                .filter(c -> {
                    String name = normalise(c.name());
                    return name.contains(needle) || needle.contains(name);
                })
                .collect(Collectors.toList());
    }

    /**
     * Lower-cases and removes the legal-form decorations and punctuation that the same company is
     * written with differently on every document.
     *
     * @param text the raw name
     * @return a comparable form of it; never {@code null}
     */
    private static String normalise(String text) {
        if (text == null) {
            return "";
        }
        return text.toLowerCase(Locale.ROOT)
                .replaceAll("\\b(d\\.?o\\.?o\\.?|llc|ltd|inc|corp(oration)?|gmbh|a\\.?d\\.?)\\b", " ")
                .replaceAll("[^a-z0-9]+", " ")
                .trim();
    }
}
