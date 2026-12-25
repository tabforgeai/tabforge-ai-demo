package api;

import java.io.ByteArrayInputStream;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import dev.langchain4j.data.document.parser.apache.tika.ApacheTikaDocumentParser;
import dyntabs.ai.EasyAI;

import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.EntityPart;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import ai.fill.FillEngine;
import ai.fill.FillResponse;
import ai.fill.FillResult;
import ai.fill.InvoiceDraft;

/**
 * Receives a document dropped on a form and answers with what to put in which field.
 *
 * <h2>Why the answer comes back on this request and not over the event stream</h2>
 * <p>The earlier design sent the result over SSE, as the proactive suggestions do. That was wrong by
 * reflex rather than by reason: <b>the browser started this</b>. A drop is an HTTP request, so the
 * response to that request is where its result belongs — no session routing, no "which tab asked",
 * no message that can arrive after the user has closed the dialog.</p>
 *
 * <p>SSE keeps the job it is actually good at: the server speaking first. Narration still flows there
 * into the Activity Panel while this request is being served; only the <i>result</i> comes back here.</p>
 *
 * <h2>The three steps, and who does which</h2>
 * <pre>
 *   1. Tika       PDF bytes            -&gt; plain text        (no model involved)
 *   2. the model  plain text           -&gt; InvoiceDraft      (values, not decisions)
 *   3. FillEngine InvoiceDraft + text  -&gt; FillResult        (every decision, in one place)
 * </pre>
 *
 * <p>The text from step 1 is handed to step 3 as well, and that is deliberate: it is what lets a
 * filled field say which line of the document it came from, without ever asking the model to report
 * on itself.</p>
 *
 * <h2>Familiar analogy</h2>
 * <p>A translator, a clerk and a filing cabinet. The translator renders the letter into the office
 * language, the clerk decides which of it may go on the form and which boxes stay blank, and the
 * cabinet is never consulted about what the letter meant. Keeping those three apart is why a wrong
 * translation cannot by itself put a wrong number in a form.</p>
 *
 * @author svetozar.radojcin
 * @see FillEngine
 */
@Path("/ai")
public class AiFillResource {

    /** Creates the resource; the REST runtime builds one per request. */
    public AiFillResource() {
    }

    private static final Logger log = LoggerFactory.getLogger(AiFillResource.class);

    /** Below this many characters a "document" is a picture with a caption, not text to read. */
    private static final int USABLE_TEXT = 100;

    @Inject
    private FillEngine fillEngine;

    /**
     * Turns a dropped document into field values.
     *
     * @param parts the multipart body; the {@code file} part carries the document
     * @return {@code 200} with a {@link FillResponse}, {@code 400} when no file arrived, or
     *         {@code 502} when extraction failed — with the provider's own message, because
     *         "something went wrong" has never helped anyone
     */
    @POST
    @Path("/fill")
    @Consumes(MediaType.MULTIPART_FORM_DATA)
    @Produces(MediaType.APPLICATION_JSON)
    public Response fill(List<EntityPart> parts) {
        byte[] bytes = null;
        String fileName = "the document";

        try {
            for (EntityPart part : parts) {
                if ("file".equals(part.getName())) {
                    bytes = part.getContent().readAllBytes();
                    fileName = part.getFileName().orElse(fileName);
                }
            }
        } catch (Exception e) {
            log.warn("Could not read the uploaded parts", e);
            return Response.status(Response.Status.BAD_REQUEST)
                    .entity(error("the upload could not be read")).build();
        }

        if (bytes == null || bytes.length == 0) {
            return Response.status(Response.Status.BAD_REQUEST)
                    .entity(error("no file arrived in the request")).build();
        }

        try {
            // 1 - bytes to text. No model, no network: a scanned image would come out empty here,
            //     and empty text is reported rather than sent to a model to hallucinate over.
            String text = new ApacheTikaDocumentParser()
                    .parse(new ByteArrayInputStream(bytes)).text();

            // See OrdersBean.USABLE_TEXT: a PDF whose page is an image can still carry a few
            // characters of text (a generator's own URL), which isBlank() happily accepts.
            if (text == null || text.strip().length() < USABLE_TEXT) {
                int found = text == null ? 0 : text.strip().length();
                log.info("Only {} characters of text in {} ({} bytes) - treated as an image",
                        found, fileName, bytes.length);
                return Response.ok(error("there is almost no text in " + fileName
                        + " - the page is most likely an image, which would need OCR")).build();
            }

            // 2 - text to values.
            InvoiceDraft draft = EasyAI.extract(InvoiceDraft.class).from(text);

            // 3 - values to decisions.
            FillResult result = fillEngine.fill(draft, text);
            log.info("Filled {} of {} fields from {}", result.filled().size(), result.total(), fileName);

            return Response.ok(FillResponse.of(result, fileName)).build();

        } catch (Exception e) {
            String message = EasyAI.extractErrorMessage(e);
            log.warn("Extraction failed for {}: {}", fileName, message);
            return Response.status(Response.Status.BAD_GATEWAY)
                    .entity(error("could not read " + fileName + ": " + message)).build();
        }
    }

    /** An error shaped like a result, so the browser has one thing to render and not two. */
    private static FillResponse error(String reason) {
        return new FillResponse("", reason, List.of(), List.of());
    }
}
