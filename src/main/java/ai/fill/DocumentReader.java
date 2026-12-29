package ai.fill;

import dyntabs.ai.fill.FillEngine;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;

import javax.imageio.ImageIO;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import dev.langchain4j.data.document.parser.apache.tika.ApacheTikaDocumentParser;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import services.VisionEkstraktor;

/**
 * <h2>DocumentReader — turns dropped bytes into text, whichever way the page allows</h2>
 *
 * <p>Everything downstream of this class works on text: {@code EasyAI.extract(InvoiceDraft.class)}
 * reads it, {@link FillEngine} fills from it, and {@code FillEngine.locate} searches it to tell the
 * user which line a value came from. This class is the single place that decides <em>how</em> that
 * text is obtained.</p>
 *
 * <h2>Why a second way was needed</h2>
 *
 * <p>The first real-world test document was made with <a href="https://fakturko.io">fakturko.io</a>,
 * an ordinary online invoice generator. Apache Tika extracts exactly <b>22 characters</b> from it:</p>
 *
 * <pre>
 * chars=22
 * ----
 *
 * https://fakturko.io
 * </pre>
 *
 * <p>The invoice itself is a picture. Every scanned invoice is the same. So refusing such a document
 * is not a rare edge case — it is a large share of what people actually have on disk.</p>
 *
 * <h2>The decision that is not obvious</h2>
 *
 * <p>When there is no text layer, the page is rendered and handed to a vision model. It would be
 * tempting to ask that model for the <em>fields</em> directly — {@code AiVisionResource} already
 * asks it for {@code {"iznos": …}} JSON. This class deliberately asks it for the <b>text of the
 * page</b> instead.</p>
 *
 * <p>The reason is provenance. An amber bar on a filled field means "a machine put this here, check
 * it", and the tooltip showing the document's own line is <em>how</em> it is checked. Ask the vision
 * model for finished fields and there is no text left to search, so every tooltip goes dark. Ask it
 * for text and the vision model does only the one thing Tika could not — pixels into characters —
 * while extraction, the resolvers, and the provenance marks all stay exactly as they were.</p>
 *
 * <h2>Familiar analogy</h2>
 *
 * <p>A colleague hands you a document you cannot read because it is a photocopy of a photocopy. You
 * do not ask them "so what is the total?" — you ask them to <em>read it out</em>, and then you do
 * your own arithmetic. That way you can still point at the line you heard it from.</p>
 *
 * @see FillEngine
 */
@ApplicationScoped
public class DocumentReader {

    private static final Logger log = LoggerFactory.getLogger(DocumentReader.class);

    /**
     * Below this many characters a "document" is a picture with a caption, not text to read.
     *
     * <p>{@code isBlank()} is not enough: {@code "\nhttps://fakturko.io"} is not blank, so those 22
     * characters once went to the model, which found no invoice in a URL and returned nothing. The
     * user saw "0 of 8 fields" and no reason.</p>
     */
    static final int USABLE_TEXT = 100;

    /**
     * How many pixels the rendered page's long edge should have.
     *
     * <p>Anthropic's vision API — which DeepSeek's compatible endpoint follows — resizes anything
     * above roughly 1568 pixels on its long edge, so sending more costs bytes and buys nothing. An
     * A4 page is 11.69 inches tall, so 1500 pixels works out to about 128 DPI.</p>
     */
    private static final float TARGET_LONG_EDGE_PIXELS = 1500f;

    /** What the vision model is asked to do: read, not interpret. */
    private static final String READ_IT_OUT =
            "Transcribe this document exactly as it appears, line by line, keeping the original "
          + "language, spelling, punctuation, number formats and date formats. Keep table rows on "
          + "one line each, with the columns separated by two spaces. Do not translate, do not "
          + "summarise, do not add any commentary - return only the text of the document.";

    @Inject
    private VisionEkstraktor vision;

    /**
     * Where a reading's text came from, so the caller can tell the user.
     */
    public enum Origin {
        /** The file carried its own text, read by Apache Tika. */
        TEXT_LAYER,
        /** The page was a picture and a vision model read it out. */
        VISION,
        /** Neither way produced usable text. */
        UNREADABLE
    }

    /**
     * One attempt at reading a document.
     *
     * @param text   the document's text, or {@code null} when {@code origin} is {@link Origin#UNREADABLE}
     * @param origin how the text was obtained
     */
    public record Reading(String text, Origin origin) {

        /** @return {@code true} when there is text worth handing to extraction */
        public boolean usable() {
            return origin != Origin.UNREADABLE;
        }

        /**
         * A sentence for the user explaining an unreadable document.
         *
         * @param fileName the name as the user dropped it
         * @return the explanation, or {@code null} when the document was readable
         */
        public String explain(String fileName) {
            return usable() ? null
                    : "Could not read any text out of " + fileName
                    + " - it is neither a text document nor a page that could be read as an image.";
        }
    }

    /**
     * Reads a dropped file, falling back to a vision model when the page holds no text.
     *
     * <p>A worked example, on the two sample documents in {@code src/main/webapp/samples}:</p>
     *
     * <table border="1">
     *   <caption>what each path yields</caption>
     *   <tr><th>file</th><th>Tika gives</th><th>result</th></tr>
     *   <tr><td>{@code faktura_djordjevic.docx}</td><td>741 chars</td>
     *       <td>{@code Reading(…, TEXT_LAYER)}</td></tr>
     *   <tr><td>a fakturko.io PDF</td><td>22 chars</td>
     *       <td>page 1 rendered, {@code Reading(…, VISION)}</td></tr>
     * </table>
     *
     * @param bytes    the file as it was uploaded
     * @param fileName the name as the user dropped it, used only for logging
     * @return what could be read, never {@code null}
     */
    public Reading read(byte[] bytes, String fileName) {
        String text = null;
        try {
            text = new ApacheTikaDocumentParser().parse(new ByteArrayInputStream(bytes)).text();
        } catch (Exception e) {
            log.info("Tika could not parse {}: {}", fileName, e.toString());
        }

        if (text != null && text.strip().length() >= USABLE_TEXT) {
            log.info("Read {} from the text layer of {}", text.strip().length(), fileName);
            return new Reading(text, Origin.TEXT_LAYER);
        }

        int found = text == null ? 0 : text.strip().length();
        log.info("Only {} characters of text in {} - trying to read the page as an image",
                found, fileName);

        byte[] png = renderFirstPage(bytes, fileName);
        if (png == null) {
            return new Reading(null, Origin.UNREADABLE);
        }

        try {
            String seen = vision.procitaj(png, "image/png", READ_IT_OUT);
            if (seen != null && seen.strip().length() >= USABLE_TEXT) {
                log.info("The vision model read {} characters off the page of {}",
                        seen.strip().length(), fileName);
                return new Reading(seen, Origin.VISION);
            }
            log.info("The vision model returned {} characters for {} - not enough to work with",
                    seen == null ? 0 : seen.strip().length(), fileName);
        } catch (Exception e) {
            log.warn("The vision model could not read {}: {}", fileName, e.toString());
        }
        return new Reading(null, Origin.UNREADABLE);
    }

    /**
     * Renders page one of a PDF to a PNG, or returns the bytes unchanged when they are already an
     * image.
     *
     * <p>Only the first page: an invoice whose fields spill onto page two is a real case, but it is
     * a different problem (which page holds which field) and it is not solved by rendering more.</p>
     *
     * @param bytes    the uploaded file
     * @param fileName used only for logging
     * @return PNG bytes to send to the vision model, or {@code null} when the file is neither a
     *         readable PDF nor an image
     */
    private byte[] renderFirstPage(byte[] bytes, String fileName) {
        if (looksLikeImage(bytes)) {
            log.info("{} is already an image - sending it to the vision model as it is", fileName);
            return bytes;
        }
        try (PDDocument pdf = Loader.loadPDF(bytes)) {
            if (pdf.getNumberOfPages() == 0) {
                return null;
            }
            PDRectangle box = pdf.getPage(0).getMediaBox();
            float longEdgeInches = Math.max(box.getWidth(), box.getHeight()) / 72f;
            float dpi = Math.min(200f, TARGET_LONG_EDGE_PIXELS / longEdgeInches);

            BufferedImage page = new PDFRenderer(pdf).renderImageWithDPI(0, dpi);
            ByteArrayOutputStream png = new ByteArrayOutputStream();
            ImageIO.write(page, "png", png);
            log.info("Rendered page 1 of {} at {} DPI to {}x{}, {} kB",
                    fileName, Math.round(dpi), page.getWidth(), page.getHeight(),
                    png.size() / 1024);
            return png.toByteArray();
        } catch (Exception e) {
            log.info("{} could not be rendered as a PDF page: {}", fileName, e.toString());
            return null;
        }
    }

    /**
     * Whether the bytes begin with the signature of an image format the vision model accepts.
     *
     * <p>The file name is not consulted on purpose: a user who drops {@code invoice.pdf} that is
     * really a JPEG should still be served.</p>
     *
     * @param b the uploaded file
     * @return {@code true} for PNG, JPEG, GIF or WebP
     */
    private static boolean looksLikeImage(byte[] b) {
        if (b == null || b.length < 12) {
            return false;
        }
        boolean png = (b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G';
        boolean jpeg = (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8;
        boolean gif = b[0] == 'G' && b[1] == 'I' && b[2] == 'F';
        boolean webp = b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F'
                && b[8] == 'W' && b[9] == 'E' && b[10] == 'B' && b[11] == 'P';
        return png || jpeg || gif || webp;
    }
}
