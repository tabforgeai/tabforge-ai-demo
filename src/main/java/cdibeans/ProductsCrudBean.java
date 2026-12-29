package cdibeans;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.primefaces.PrimeFaces;
import org.primefaces.event.FileUploadEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import ai.fill.DocumentReader;
import dyntabs.ai.fill.FillEngine;
import dyntabs.ai.fill.FillField;
import dyntabs.ai.fill.FillResult;
import dyntabs.ai.fill.FilledField;
import ai.fill.ProductCategory;
import ai.fill.ProductDraft;
import dyntabs.ai.EasyAI;
import dyntabs.BaseDyntabCdiBean;
import dyntabs.DynTabManager;
import dyntabs.JsfUtils;
import dyntabs.annotation.DynTab;
import dyntabs.scope.TabScoped;
import jakarta.annotation.PostConstruct;
import jakarta.faces.application.FacesMessage;
import jakarta.faces.context.FacesContext;
import jakarta.inject.Inject;
import jakarta.inject.Named;
import model.Product;
import security.AccessCheck;
import services.ProductService;

@Named
@TabScoped
@DynTab(name = "ProductsCrudDynTab", uniqueIdentifier = "ProductsCrud", title = "Products - CRUD demo", includePage = "/WEB-INF/include/proizvodi/products_crud.xhtml", closeable = true, trackActivity = true)

public class ProductsCrudBean extends BaseDyntabCdiBean {

	private static final Logger log = LoggerFactory.getLogger(ProductsCrudBean.class);
	private static final long serialVersionUID = 1L;

	private List<Product> products;

	private Product selectedProduct;

	// to be used in CRUD operation, referenced in the dialog's UI properties:
	private Product productData;

	public Product getProductData() {
		return productData;
	}

	public void setProductData(Product productData) {
		this.productData = productData;
	}

	@Inject
	private ProductService productService;

	@PostConstruct
	public void init() {
		this.products = this.productService.getClonedProducts(100);
	}

	public List<Product> getProducts() {
		return products;
	}

	public Product getSelectedProduct() {
		return selectedProduct;
	}

	public void setSelectedProduct(Product selectedProduct) {
		this.selectedProduct = selectedProduct;
	}

	public void openNew() {
		setProductData(new Product());
		// A marker left from the previous document would claim that a field the user is looking
		// at came from a file that is no longer on the screen.
		aiSource.clear();
		fillSummary = null;
	}

	public void saveProduct() {
		if (this.productData.getCode() == null) {// create new
			this.productData.setCode(UUID.randomUUID().toString().replaceAll("-", "").substring(0, 9));
			this.products.addFirst(this.productData);
			FacesContext.getCurrentInstance().addMessage(null, new FacesMessage("Product Added"));
		} else {// update current
			FacesContext.getCurrentInstance().addMessage(null, new FacesMessage("Product Updated"));
		}
		// make product we worked with in dialog, as selected row in p:dataTable:
		setSelectedProduct(getProductData());
		// Close the CRUD dialog:
		// PrimeFaces.current().executeScript("PF('manageProductDialog').hide()");
		getDynTab().getDynTabVisibleMap().remove("dlg_tabB1");
		JsfUtils.refreshComponentInDynamicTab("dlg_tabB1", getDynTabId());
		// refresh p:dataTable and msgs:
		JsfUtils.refreshComponentInDynamicTab("tabB1", getDynTabId());
		PrimeFaces.current().ajax().update("mainForm:msgs");
	}

	public void deleteProduct() {
		this.products.remove(this.selectedProduct);
		this.selectedProduct = null;
		FacesContext.getCurrentInstance().addMessage(null, new FacesMessage("Product Removed"));
		JsfUtils.refreshComponentInDynamicTab("tabB1", getDynTabId());
		PrimeFaces.current().ajax().update("mainForm:msgs");
	}

	public void launchProductEditDynTab(Product prod) {
		DynTabManager.getCurrentInstance().launchDynamicTab("ProductEdit" + prod.getCode() + "DynTab",
				"Edit Product " + prod.getName(), "/WEB-INF/include/proizvodi/product_edit.xhtml",
				"ProductEdit" + prod.getCode(), // UniqueIdentifier taba
				true, cdibeans.ProductEditBean.class,
				java.util.Map.of("product", prod, "callerID", this.getUniqueIdentifier()));
	}

	@AccessCheck(resourceDisplayName = "New Product In DynTab", allowedRoles = { "ADMIN" })
	public void launchNewProductDynTab() {
		String randomUnique = UUID.randomUUID().toString();
		DynTabManager.getCurrentInstance().launchDynamicTab("ProductEdit" + randomUnique + "DynTab", "New Product",
				"/WEB-INF/include/proizvodi/product_edit.xhtml", "ProductEdit" + randomUnique, // UniqueIdentifier taba
				true, cdibeans.ProductEditBean.class, java.util.Map.of("callerID", this.getUniqueIdentifier()));
	}

	/**
	 *  
	 */
	@Override
	protected void onJobFlowReturn(String senderId, Object jobFlowReturnValue) {
		super.onJobFlowReturn(senderId, jobFlowReturnValue);
		log.debug("ProductsCrudBean.onJobFlowReturn(), senderId = {}, jobFlowReturnValue = {}", senderId,
				jobFlowReturnValue);
		if (senderId != null && senderId.contains("ProductEdit")) {
			// cast jobFlowReturnValue to the Product (we can do this, because we sent
			// Product as return
			// value through id="saveBtn" btn, product_edit.xhtml)
			Product prod = (Product) jobFlowReturnValue;
			// new or existing one?
			if (prod.getCode() == null) {// new
				prod.setCode(UUID.randomUUID().toString().replaceAll("-", "").substring(0, 9));
				this.products.addFirst(prod);
				FacesContext.getCurrentInstance().addMessage(null, new FacesMessage("Product Added"));
			} else {// existing one
				int index = products.indexOf(prod);
				if (index != -1) {
					products.set(index, prod);
					FacesContext.getCurrentInstance().addMessage(null, new FacesMessage("Product Updated"));
				}

			}
			// make product we worked with in dialog, as selected row in p:dataTable:
			setSelectedProduct(prod);
			// refresh dataTable:
			// refresh p:dataTable and msgs:
			JsfUtils.refreshComponentInDynamicTab("tabB1", getDynTabId());
			PrimeFaces.current().ajax().update("mainForm:msgs");

		}
	}


	// ===================================================================================
	// DROP-TO-FILL - the second form.
	//
	// Everything above this line is the CRUD demo as it has always been. Everything below
	// reads a supplier offer and fills the dialog from it, using the same ai.fill engine
	// the invoice uses. The point of doing it twice is in apply(String, Object) below.
	// ===================================================================================

	@Inject
	private DocumentReader documentReader;

	@Inject
	private FillEngine fillEngine;

	/** Component id to the line of the document its value was read from. */
	private final Map<String, String> aiSource = new LinkedHashMap<>();

	/** What to tell the user about the last document that was dropped. */
	private String fillSummary;

	/**
	 * Reads a dropped supplier offer and fills the product dialog from it.
	 *
	 * @param event the upload, carrying the file the user dropped
	 */
	public void handleProductDrop(FileUploadEvent event) {
		String fileName = event.getFile().getFileName();
		byte[] bytes = event.getFile().getContent();
		long startedAt = System.currentTimeMillis();

		try {
			DocumentReader.Reading reading = documentReader.read(bytes, fileName);
			if (!reading.usable()) {
				fillSummary = reading.explain(fileName);
				return;
			}
			String text = reading.text();

			ProductDraft draft = EasyAI.extract(ProductDraft.class).from(text);
			FillResult result = fillEngine.fill(draft, text);

			aiSource.clear();
			for (FilledField field : result.filled()) {
				apply(field.componentId(), field.value());
				aiSource.put(field.componentId(), field.sourceText());
			}
			fillSummary = result.summary(fileName)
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
	 * Puts one value the engine decided on into the form.
	 *
	 * <h2>Why this method is the answer to the question the second form was built to ask</h2>
	 *
	 * <p>{@code OrdersBean.apply} looks almost identical and is, underneath, a different thing:</p>
	 *
	 * <pre>
	 * OrdersBean:          case "currency" -&gt; currency = (String) value;
	 * ProductsCrudBean:    case "category" -&gt; productData.setCategory(((ProductCategory) value).formValue());
	 * </pre>
	 *
	 * <p>One assigns to a field of the bean; the other reaches into a domain object the bean holds,
	 * and converts an enum into the string the radio group binds on the way. A library cannot write
	 * either of them. It could offer to match component ids to property names by reflection, and
	 * that would work for {@code name} and {@code price} - then fail silently on
	 * {@code customer -> invoiceCustomerId} and on this enum, which is exactly the half where a
	 * mistake is expensive.</p>
	 *
	 * <p>So the line is drawn here: <b>reading the document, deciding what may be filled and
	 * remembering where each value came from is the engine's work; putting a value into a form is
	 * the application's.</b> Nine lines of switch per form is a small price for the engine never
	 * having to guess what your screen is made of.</p>
	 *
	 * @param componentId the id named by {@link FillField}, matching the component in the dialog
	 * @param value       what the engine decided this field may hold
	 */
	private void apply(String componentId, Object value) {
		switch (componentId) {
			case "name" -> productData.setName((String) value);
			case "description" -> productData.setDescription((String) value);
			case "category" -> productData.setCategory(((ProductCategory) value).formValue());
			case "price" -> productData.setPrice((Double) value);
			case "quantity" -> productData.setQuantity((Integer) value);
			default -> log.warn("No property for component id {} - check @FillField", componentId);
		}
	}

	/**
	 * @param componentId the id of a field in the dialog
	 * @return whether that field still holds exactly what the machine read
	 */
	public boolean isAiFilled(String componentId) {
		return aiSource.containsKey(componentId);
	}

	/**
	 * @param componentId the id of a field in the dialog
	 * @return the line of the document the value came from, or an empty string
	 */
	public String getSourceOf(String componentId) {
		String source = aiSource.get(componentId);
		return source == null ? "" : source;
	}

	/**
	 * Gives up the claim that a machine filled a field, because the user has just edited it.
	 *
	 * @param componentId the id of the field the user touched
	 */
	public void clearMark(String componentId) {
		aiSource.remove(componentId);
	}

	/** @return what to tell the user about the last document dropped, or {@code null} */
	public String getFillSummary() {
		return fillSummary;
	}
}
