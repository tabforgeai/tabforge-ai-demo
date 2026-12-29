package ai.fill;

import dyntabs.ai.fill.FillResult;
import dyntabs.ai.fill.FillResolver;
import dyntabs.ai.fill.Resolution;

import java.util.List;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import ai.fill.CustomerCatalog.Customer;

/**
 * Turns the customer name a document used into the id the form field stores.
 *
 * <h2>The one line that matters</h2>
 * <p>{@code invoice_0000001.pdf} says {@code Billed To: Test Client}. The form holds {@code 4711}.
 * This class is the only thing standing between those two, and the only thing stopping a language
 * model from supplying an id of its own invention — which it would do fluently, consistently, and
 * for the wrong company.</p>
 *
 * <h2>Three answers, and why the third one exists</h2>
 * <pre>
 *   "Test Client"  -&gt; one match   -&gt; Resolution.of(4711, "Test Client")
 *   "Umbrella Inc" -&gt; no match    -&gt; Resolution.notFound("no customer matches ...")
 *   "Acme"         -&gt; two matches -&gt; Resolution.ambiguous("2 customers match ...")
 * </pre>
 *
 * <p>The third answer is the point of the whole class. Returning {@code hits.get(0)} when two
 * customers match would make this method shorter, make the demo smoother, and one day send an
 * invoice to Acme Corporation that belonged to Acme Corp. <b>Several matches is an answer, not a
 * problem to be rounded away.</b></p>
 *
 * <h2>Familiar analogy</h2>
 * <p>A bank teller handed a transfer slip saying "to Marko" does not pick the Marko whose account he
 * opened last week. He asks. The asking is not a failure of the teller — it is the teller working
 * correctly.</p>
 *
 * <h2>What happens next</h2>
 * <p>Only {@code RESOLVED} puts a value in the field. The other two leave it empty and their
 * {@code reason} reaches the user as a sentence through {@link FillResult#summary(String)} — so a
 * field left blank always comes with an explanation of which kind of blank it is.</p>
 *
 * @author svetozar.radojcin
 * @see FillResolver
 * @see CustomerCatalog
 */
@ApplicationScoped
public class CustomerResolver implements FillResolver<Long> {

    /** Creates the resolver; CDI builds one per application. */
    public CustomerResolver() {
    }

    @Inject
    private CustomerCatalog customers;

    /**
     * Looks the name up and reports one of the three outcomes.
     *
     * @param fromDocument the billed-to name exactly as the document wrote it
     * @return the single match, or why there is not exactly one
     */
    @Override
    public Resolution<Long> resolve(String fromDocument) {
        List<Customer> hits = customers.findByNameLike(fromDocument);

        if (hits.size() == 1) {
            Customer only = hits.get(0);
            return Resolution.of(only.id(), only.name());
        }
        if (hits.isEmpty()) {
            return Resolution.notFound("no customer matches \"" + fromDocument + "\"");
        }
        return Resolution.ambiguous(hits.size() + " customers match \"" + fromDocument
                + "\" (" + names(hits) + ") - choose one");
    }

    /**
     * Joins the matched names so the user sees what the choice is between, rather than only that
     * there is one.
     *
     * @param hits the matches
     * @return the names, comma separated
     */
    private static String names(List<Customer> hits) {
        return hits.stream().map(Customer::name).reduce((a, b) -> a + ", " + b).orElse("");
    }
}
