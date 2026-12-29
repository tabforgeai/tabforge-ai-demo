package cdibeans;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.primefaces.PrimeFaces;
import org.primefaces.event.FileUploadEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import ai.fill.CustomerCatalog;
import dyntabs.ai.fill.FilledField;
import ai.fill.DocumentReader;
import dyntabs.ai.fill.FillEngine;
import ai.fill.InvoiceRow;
import ai.fill.LineItem;
import ai.fill.TotalsCheck;
import dyntabs.ai.fill.FillResult;
import ai.fill.InvoiceDraft;
import dyntabs.BaseDyntabCdiBean;
import dyntabs.ai.EasyAI;
import dyntabs.ai.activity.ActivityContext;
import dyntabs.ai.activity.ActivityStore;
import dyntabs.annotation.DynTab;
import dyntabs.scope.TabScoped;
import interfaces.OrdersAssistant;
import jakarta.faces.application.FacesMessage;
import jakarta.faces.context.FacesContext;
import jakarta.inject.Inject;
import jakarta.inject.Named;
import model.DemoOrder;
import services.OrderActivityService;
import services.OrderCatalog;
import services.OrderService;
import services.SuggestionAdvisor;

/**
 * Backing bean for the <b>"Orders — Ambient Memory"</b> demo tab, the showcase for TabForge's ambient
 * activity feature.
 *
 * <h2>What this tab demonstrates</h2>
 * <p>It closes the UI&rarr;AI loop end to end:</p>
 * <ol>
 *   <li><b>Navigation capture (zero code):</b> {@code @DynTab(trackActivity = true)} makes opening or
 *       re-selecting this tab record a {@code NAVIGATION} event automatically.</li>
 *   <li><b>Business-action capture (one annotation):</b> clicking a row calls
 *       {@link OrderActivityService#viewOrder(String)}, whose {@code @ActivityTracked} annotation records
 *       "viewed order ORD-00x".</li>
 *   <li><b>Context injection (one builder call):</b> the {@link OrdersAssistant} is built with
 *       {@link dyntabs.ai.AssistantBuilder#withActivityContext(ActivityContext) withActivityContext(...)}
 *       scoped to <em>this</em> tab and session, so the user's recent actions are folded into the prompt
 *       on every question.</li>
 * </ol>
 * <p>The payoff: the user opens an order, types "cancel this" with no id, and the assistant resolves
 * "this" to the order it saw them open and calls {@link OrderService#cancelOrder(String)}.</p>
 *
 * <p><b>Familiar analogy:</b> a desk with a CCTV log. The tab is the desk, {@code trackActivity} and
 * {@code @ActivityTracked} are the cameras quietly noting what you touch, and the assistant is an aide
 * who reviews the last few minutes of footage before answering — so "cancel that" just works.</p>
 *
 * <h2>Tab-id scoping (why it lines up)</h2>
 * <p>The library stamps every recorded event with {@code TabScopedContextHolder.getCurrentTabId()},
 * which equals {@link #getDynTabId()}. We therefore scope the {@link ActivityContext} with the same
 * {@code getDynTabId()}, guaranteeing the read-side sees exactly what the capture-side wrote for this
 * tab.</p>
 */
@Named
@TabScoped
@DynTab(name = "OrdersDynTab", uniqueIdentifier = "Orders", title = "Orders - Ambient Memory",
        includePage = "/WEB-INF/include/orders/orders.xhtml", closeable = true, trackActivity = true)
public class OrdersBean extends BaseDyntabCdiBean {

    private static final Logger log = LoggerFactory.getLogger(OrdersBean.class);
    private static final long serialVersionUID = 1L;

    /** The AI's tools: operations it may perform on orders (find, cancel). */
    @Inject
    private OrderService orderService;

    /** The UI-action capture point: records "user viewed order X" via {@code @ActivityTracked}. */
    @Inject
    private OrderActivityService orderActivityService;

    /** The shared, application-scoped ambient timeline — written by the recorder, read by our context. */
    @Inject
    private ActivityStore activityStore;

    /** The single source of truth for the demo's sample orders — shared with the proactive rule. */
    @Inject
    private OrderCatalog orderCatalog;

    /**
     * The proactive-suggestion engine. Opening a row (below) not only records an activity event but also
     * <em>pokes</em> this advisor, which decides — deterministically — whether the recent pattern of views
     * is worth an unprompted suggestion in the AI panel.
     */
    @Inject
    private SuggestionAdvisor suggestionAdvisor;

    /** The assistant proxy, built once on tab open and wired to read this tab's activity each call. */
    private OrdersAssistant assistant;

    private DemoOrder selectedOrder;
    private String orderDetail = "";

    private final List<String> chatLog = new ArrayList<>();
    private String userMessage = "";

    /**
     * Build the tab's state when it is opened.
     *
     * <p>Called by the framework through {@code callAccessPointMethod()} the first time this tab is
     * launched. Here we load the demo orders and assemble the {@link OrdersAssistant}, binding it to an
     * {@link ActivityContext} scoped to the current session and <em>this</em> tab so that every later
     * question is answered with the user's freshest activity in view.</p>
     *
     * @param parameters launch parameters passed by the tab manager (unused in this demo)
     */
    @Override
    protected void accessPointMethod(Map parameters) {
        super.accessPointMethod(parameters);

        // Scope the ambient context to this user's session and this exact tab. getDynTabId() is the same
        // id the recorder stamps onto events, so the read-side and write-side agree on "this tab".
        ActivityContext activityContext = ActivityContext.of(activityStore)
                .forSession(activityRecorder.currentSessionId())
                .forTab(getDynTabId())
                .build();

        // withTools  -> the model can actually find/cancel orders.
        // withActivityContext -> the model is told, on every call, what the user just did in this tab,
        //                        so it can resolve "this"/"that" order without an explicit id.
        this.assistant = EasyAI.assistant(OrdersAssistant.class)
                .withTools(orderService)
                .withActivityContext(activityContext)
                .build();

        log.debug("OrdersBean opened: tabId={}, session={}", getDynTabId(),
                activityRecorder.currentSessionId());
    }

    /**
     * Open one order from the table for review.
     *
     * <p>Called by the row's "Open" button. Delegates to {@link OrderActivityService#viewOrder(String)}
     * — which, being {@code @ActivityTracked}, records the "viewed order" event that later lets the
     * assistant resolve deictic references — and shows the returned summary in the detail panel.</p>
     *
     * @param order the order row the user clicked
     */
    public void openOrder(DemoOrder order) {
        this.selectedOrder = order;
        // Records the "viewed order" activity event (via @ActivityTracked) BEFORE we return, so the
        // advisor below sees it when it re-reads the recent timeline.
        this.orderDetail = orderActivityService.viewOrder(order.getId());

        // Proactive hook: let the advisor look at what the user has been viewing and, if a rule fires,
        // push an unprompted suggestion into the AI panel. The call is fire-and-forget and never throws
        // — a proactive nicety must never break the click that triggered it.
        suggestionAdvisor.onOrderViewed(activityRecorder.currentSessionId());
    }

    /**
     * Send the typed message to the assistant and append the exchange to the on-screen log.
     *
     * <p>Called by the chat's send button. The assistant re-reads this tab's recent activity before
     * answering, so a message like "cancel this" is resolved against the most recently viewed order.</p>
     */
    public void ask() {
        if (userMessage == null || userMessage.isBlank()) {
            return;
        }
        String question = userMessage.trim();
        chatLog.add("<b>You:</b> " + question);
        try {
            String answer = assistant.ask(question);
            chatLog.add("<b>AI:</b> " + answer);
            userMessage = "";
        } catch (Exception ex) {
            log.error("OrdersAssistant.ask() failed: {}", ex.getMessage(), ex);
            FacesMessage msg = new FacesMessage(FacesMessage.SEVERITY_ERROR,
                    EasyAI.extractErrorMessage(ex), ex.getMessage());
            PrimeFaces.current().dialog().showMessageDynamic(msg);
        }
    }

    // --- getters / setters ---------------------------------------------------

    /** @return the demo orders from the shared {@link OrderCatalog} (the table's data). */
    public List<DemoOrder> getOrders() {
        return orderCatalog.all();
    }

    public DemoOrder getSelectedOrder() {
        return selectedOrder;
    }

    public void setSelectedOrder(DemoOrder selectedOrder) {
        this.selectedOrder = selectedOrder;
    }

    public String getOrderDetail() {
        return orderDetail;
    }

    public List<String> getChatLog() {
        return chatLog;
    }

    public String getUserMessage() {
        return userMessage;
    }

    public void setUserMessage(String userMessage) {
        this.userMessage = userMessage;
    }

    // ===================================================================================
    // DROP-TO-FILL — drop an invoice PDF on the New invoice dialog and it fills itself.
    //
    // Why the file goes to a bean and not to the REST endpoint this feature also has:
    // because this is JSF. p:fileUpload posts the file, the listener below runs, the
    // properties are set and the dialog re-renders. The values never become text and come
    // back - they stay LocalDate, BigDecimal and Long the whole way, so the field converters
    // and validators do exactly what they do for anything a human types.
    //
    // POST /api/ai/fill does the same work for callers that are not a browser. Same engine,
    // same rules; only the transport differs.
    // ===================================================================================

    @Inject
    private DocumentReader documentReader;

    @Inject
    private FillEngine fillEngine;

    @Inject
    private CustomerCatalog customerCatalog;

    private Long invoiceCustomerId;
    private String invoiceNumber;
    private LocalDate issueDate;
    private LocalDate dueDate;
    private String currency;
    private BigDecimal totalAmount;
    private String description;
    private String note;

    /** Component id -> the document wording its value was read from. Empty for anything typed. */
    private final Map<String, String> aiSource = new LinkedHashMap<>();

    /** The sentence shown under the dialog, skipped fields included. */
    private String fillSummary = "";

    /**
     * Empties the dialog before it opens.
     *
     * <p>Including {@link #aiSource}: a marker left over from the previous document would claim
     * that a field the user is looking at came from a file that is no longer on the screen.</p>
     */
    public void newInvoice() {
        invoiceRows.clear();
        recheckTotals();
        invoiceCustomerId = null;
        invoiceNumber = null;
        issueDate = null;
        dueDate = null;
        currency = null;
        totalAmount = null;
        description = null;
        note = null;
        aiSource.clear();
        fillSummary = "";
    }

    /**
     * Reads the dropped document and fills what may honestly be filled.
     *
     * <p>Three steps, and the middle one is the only one a model touches:</p>
     * <ol>
     *   <li>Tika turns the bytes into text. A scanned image yields nothing here, and nothing is
     *       what gets reported - an empty page is never handed to a model to improvise over.</li>
     *   <li>{@code EasyAI.extract} turns the text into an {@link InvoiceDraft}: values, no decisions.</li>
     *   <li>{@link FillEngine} decides what may reach a field, and what stays empty with a reason.</li>
     * </ol>
     *
     * @param event the PrimeFaces upload event carrying the dropped file
     */

    /**
     * The invoice rows on screen, in the order the document had them.
     *
     * <p>Never {@code null}: an empty table with an "Add row" button is a working form, and a null
     * check in a page is a bug waiting for the first invoice that has no rows.</p>
     */
    private List<InvoiceRow> invoiceRows = new ArrayList<>();

    /** Whether the rows add up to the total the document states. Recomputed on every change. */
    private TotalsCheck totalsCheck = TotalsCheck.of(List.of(), null);

    /** @return the rows of the invoice table */
    public List<InvoiceRow> getInvoiceRows() { return invoiceRows; }

    /**
     * @return the sentence warning that the rows and the stated total disagree, or {@code null}
     *         when they agree and nothing needs saying
     */
    public String getTotalsWarning() { return totalsCheck.message(); }

    /** @return what the rows come to, for the table's footer */
    public java.math.BigDecimal getRowsTotal() { return totalsCheck.sumOfRows(); }

    /**
     * Adds an empty row for the user to type into.
     *
     * <p>It is not marked as AI-filled, because it was not: the amber bar is a statement about
     * where a value came from, and this one came from a button.</p>
     */
    public void addInvoiceRow() {
        invoiceRows.add(new InvoiceRow());
        recheckTotals();
    }

    /**
     * Removes a row the document should never have had.
     *
     * @param row the row to drop
     */
    public void removeInvoiceRow(InvoiceRow row) {
        invoiceRows.remove(row);
        recheckTotals();
    }

    /**
     * Re-adds the rows and compares them with the stated total.
     *
     * <p>Called after every edit rather than computed in a getter: a getter is called many times
     * per render, and arithmetic that runs on a schedule nobody controls is how a form starts
     * showing figures from the render before last.</p>
     */
    public void recheckTotals() {
        totalsCheck = TotalsCheck.of(invoiceRows, totalAmount);
    }

    public void handleInvoiceDrop(FileUploadEvent event) {
        String fileName = event.getFile().getFileName();
        byte[] bytes = event.getFile().getContent();
        long startedAt = System.currentTimeMillis();

        try {
            // DocumentReader decides how the text is obtained: the file's own text layer when it
            // has one, and otherwise the page rendered and read out by a vision model. Everything
            // below this line is the same either way - including locate(), which still has real
            // document text to search, so the provenance tooltips survive an image-only page.
            DocumentReader.Reading reading = documentReader.read(bytes, fileName);
            if (!reading.usable()) {
                fillSummary = reading.explain(fileName);
                return;
            }
            String text = reading.text();

            InvoiceDraft draft = EasyAI.extract(InvoiceDraft.class).from(text);
            FillResult result = fillEngine.fill(draft, text);

            aiSource.clear();
            for (FilledField field : result.filled()) {
                apply(field.componentId(), field.value());
                aiSource.put(field.componentId(), field.sourceText());
            }
            // The rows carry no @FillField, so FillEngine left them alone - see LineItem for why a
            // table is not one decision. Each row keeps the line of the document it came from, so
            // the table can make the same provenance promise the scalar fields make.
            invoiceRows.clear();
            if (draft.getItems() != null) {
                for (LineItem item : draft.getItems()) {
                    invoiceRows.add(new InvoiceRow(item, FillEngine.locate(text, item.description())));
                }
            }
            recheckTotals();

            fillSummary = result.summary(fileName)
                    + (invoiceRows.isEmpty() ? ""
                       : "\nThe invoice table has " + invoiceRows.size()
                         + (invoiceRows.size() == 1 ? " row." : " rows."))
                    + (reading.origin() == DocumentReader.Origin.VISION
                       ? "\nThere was no text in the file, so the page was read as an image."
                       : "");
            log.info("Drop-to-fill: {} of {} fields from {} in {} ms (read via {})",
                    result.filled().size(), result.total(), fileName,
                    System.currentTimeMillis() - startedAt, reading.origin());

        } catch (Exception e) {
            fillSummary = "Could not read " + fileName + ": " + EasyAI.extractErrorMessage(e);
            log.warn("Drop-to-fill failed for {}", fileName, e);
        }
    }

    /**
     * Puts one already-converted value where it belongs.
     *
     * <p>No parsing happens here, and that is the point: the engine handed over a {@code LocalDate},
     * a {@code BigDecimal} and a resolved {@code Long}, so this method only assigns. Every place a
     * string would have to be parsed back into a type is a place a format can be misread.</p>
     *
     * @param componentId the field the value is destined for
     * @param value       the converted value
     */
    private void apply(String componentId, Object value) {
        switch (componentId) {
            case "customer" -> invoiceCustomerId = (Long) value;
            case "invoiceNumber" -> invoiceNumber = (String) value;
            case "issueDate" -> issueDate = (LocalDate) value;
            case "dueDate" -> dueDate = (LocalDate) value;
            case "currency" -> currency = (String) value;
            case "totalAmount" -> totalAmount = (BigDecimal) value;
            case "description" -> description = (String) value;
            case "note" -> note = (String) value;
            default -> log.warn("No property for component id {} - check @FillField", componentId);
        }
    }

    /**
     * Whether a field still holds what the AI put there.
     *
     * @param componentId the field
     * @return {@code true} while the value is the AI's and untouched
     */
    public boolean isAiFilled(String componentId) {
        return aiSource.containsKey(componentId);
    }

    /**
     * The document wording behind a field, for its tooltip.
     *
     * @param componentId the field
     * @return the source text, or an empty string when the value is not the AI's
     */
    public String getSourceOf(String componentId) {
        return aiSource.getOrDefault(componentId, "");
    }

    /**
     * Drops the AI marker from a field the user has edited.
     *
     * <p>From the first keystroke the value is theirs. A badge still saying the AI filled it would
     * be a lie about authorship - the kind that costs an afternoon when two people argue over who
     * entered the wrong amount.</p>
     *
     * @param componentId the field the user changed
     */
    public void clearMark(String componentId) {
        aiSource.remove(componentId);
    }

    /** @return the customers for the dialog's dropdown */
    public List<CustomerCatalog.Customer> getCustomers() {
        return customerCatalog.findAll();
    }

    /** @return the sentence to show under the dialog, skipped fields included */
    public String getFillSummary() {
        return fillSummary;
    }

    /** @return the chosen customer's id */
    public Long getInvoiceCustomerId() {
        return invoiceCustomerId;
    }

    /** @param invoiceCustomerId the chosen customer's id */
    public void setInvoiceCustomerId(Long invoiceCustomerId) {
        this.invoiceCustomerId = invoiceCustomerId;
    }

    /** @return the invoice number, leading zeros intact */
    public String getInvoiceNumber() {
        return invoiceNumber;
    }

    /** @param invoiceNumber the invoice number */
    public void setInvoiceNumber(String invoiceNumber) {
        this.invoiceNumber = invoiceNumber;
    }

    /** @return the date of issue */
    public LocalDate getIssueDate() {
        return issueDate;
    }

    /** @param issueDate the date of issue */
    public void setIssueDate(LocalDate issueDate) {
        this.issueDate = issueDate;
    }

    /** @return the date payment is due */
    public LocalDate getDueDate() {
        return dueDate;
    }

    /** @param dueDate the date payment is due */
    public void setDueDate(LocalDate dueDate) {
        this.dueDate = dueDate;
    }

    /** @return the three-letter currency code */
    public String getCurrency() {
        return currency;
    }

    /** @param currency the three-letter currency code */
    public void setCurrency(String currency) {
        this.currency = currency;
    }

    /** @return the amount due */
    public BigDecimal getTotalAmount() {
        return totalAmount;
    }

    /** @param totalAmount the amount due */
    public void setTotalAmount(BigDecimal totalAmount) {
        this.totalAmount = totalAmount;
    }

    /** @return what was invoiced */
    public String getDescription() {
        return description;
    }

    /** @param description what was invoiced */
    public void setDescription(String description) {
        this.description = description;
    }

    /** @return the free-text note */
    public String getNote() {
        return note;
    }

    /** @param note the free-text note */
    public void setNote(String note) {
        this.note = note;
    }
}
