package dev.diegobarrioh.forma.adapter.mercadona;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.diegobarrioh.forma.application.ImportableProduct;
import dev.diegobarrioh.forma.application.StoreCatalogSource;
import dev.diegobarrioh.forma.application.StoreCatalogUnavailableException;
import dev.diegobarrioh.forma.application.StoreCategoryNode;
import dev.diegobarrioh.forma.domain.PackageSizeParser;
import dev.diegobarrioh.forma.domain.PackageSizeParser.ParsedPackage;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Reads Mercadona's own catalogue off the JSON their shop serves at {@code
 * tienda.mercadona.es/api/} (FOR-194).
 *
 * <p><strong>This is not a public API.</strong> It is the shop's own, undocumented, unversioned and
 * free to change or refuse at any time. Everything here is written to that fact: one snapshot per
 * {@link #CACHE_TTL}, a subcategory that fails is skipped rather than fatal, and failures surface
 * as {@link StoreCatalogUnavailableException} so the import degrades on its own without taking a
 * catalog screen with it. It is a convenience for filling our catalog, never a dependency of it.
 *
 * <p><strong>Why a full crawl.</strong> Their API has no search endpoint — {@code
 * /api/products/?q=}, {@code /api/search/} and {@code /api/products/search/} all answer 404; the
 * shop's own search runs on a separate Algolia service with keys embedded in their frontend, which
 * is not something to build on. So answering "which products look like oats" means holding the
 * shelf: 26 categories, 151 subcategories, ~4,600 products, one request each. Once per day, not
 * once per question.
 *
 * <p><strong>What it cannot give us.</strong> Their {@code nutrition_information} carries allergens
 * and an ingredients string — no kcal, no macros. This fills {@code store_product}; {@code
 * food_catalog} stays hand-curated, and which food a product *is* remains an admin's judgement.
 */
@Component
public class MercadonaCatalogAdapter implements StoreCatalogSource {

  private static final Logger log = LoggerFactory.getLogger(MercadonaCatalogAdapter.class);

  private static final String CATEGORIES_URL = "https://tienda.mercadona.es/api/categories/";
  private static final String PRODUCT_URL = "https://tienda.mercadona.es/api/products/";
  private static final ObjectMapper MAPPER = new ObjectMapper();

  /**
   * Long enough that browsing the admin screen never triggers a second crawl, short enough that a
   * price is at worst a day old. The screen shows when the snapshot was taken, so a stale figure
   * looks stale rather than authoritative.
   */
  private static final Duration CACHE_TTL = Duration.ofHours(24);

  private final MercadonaHttpTransport transport;

  private List<ImportableProduct> snapshot;
  private Instant snapshotTakenAt;

  public MercadonaCatalogAdapter(MercadonaHttpTransport transport) {
    this.transport = transport;
  }

  @Override
  public String store() {
    return "MERCADONA";
  }

  /**
   * Mercadona's own aisles, two levels deep, from a single request (V46).
   *
   * <p>The index at {@code /api/categories/} already carries both levels — 26 headings, each with
   * its subcategories — so reading the tree costs one call. It deliberately does NOT go a third
   * level deep: the shelves below a subcategory only appear in the per-subcategory responses, and
   * fetching 151 of them to record a level nobody has asked to browse by would make asking for the
   * aisles as expensive as importing the entire catalogue.
   *
   * <p>Not cached, unlike {@link #products()}: this is one small request, and a sync is something
   * somebody asks for precisely when they think the shop has changed.
   *
   * @throws StoreCatalogUnavailableException when the shop cannot be reached. Answering with an
   *     empty list instead would tell the caller "this shop publishes no aisles", which is a
   *     different fact and one that would put every stored aisle at risk of being retired at once.
   */
  @Override
  public List<StoreCategoryNode> categories() {
    JsonNode index = parse(transport.get(CATEGORIES_URL));
    List<StoreCategoryNode> roots = new ArrayList<>();
    for (JsonNode root : index.path("results")) {
      List<StoreCategoryNode> children = new ArrayList<>();
      for (JsonNode subcategory : root.path("categories")) {
        // `published` is the shop saying it is not selling from that shelf today. Offering it would
        // send somebody to an aisle that is not there.
        if (subcategory.path("published").asBoolean(true)) {
          children.add(
              new StoreCategoryNode(
                  subcategory.path("id").asText(), subcategory.path("name").asText(), List.of()));
        }
      }
      // A heading with nothing left under it is a heading for an empty shelf.
      if (!children.isEmpty()) {
        roots.add(
            new StoreCategoryNode(
                root.path("id").asText(), root.path("name").asText(), List.copyOf(children)));
      }
    }
    return List.copyOf(roots);
  }

  @Override
  public synchronized List<ImportableProduct> products() {
    if (snapshot == null || Instant.now().isAfter(snapshotTakenAt.plus(CACHE_TTL))) {
      snapshot = crawl();
      snapshotTakenAt = Instant.now();
    }
    return snapshot;
  }

  /**
   * One product, straight from the shop.
   *
   * <p>Deliberately not answered from the snapshot: a refresh is asked for precisely when the held
   * copy might be stale, and this is one request rather than 151.
   *
   * <p>A product the shop has stopped listing answers 404/410, which the transport turns into
   * {@link MercadonaProductNotFoundException}. That is a real answer — the product is gone — so it
   * becomes an empty Optional. Any other transport or server failure propagates as {@link
   * StoreCatalogUnavailableException} so a temporary network outage never marks products
   * unavailable.
   */
  @Override
  public Optional<ImportableProduct> findByExternalId(String externalId) {
    JsonNode product;
    try {
      product = parse(transport.get(PRODUCT_URL + externalId + "/"));
    } catch (MercadonaProductNotFoundException ex) {
      log.info("Mercadona: el producto {} ya no está disponible ({})", externalId, ex.getMessage());
      return Optional.empty();
    }
    JsonNode shelf = product.path("categories");
    JsonNode deepest = shelf.isEmpty() ? null : shelf.get(shelf.size() - 1);
    return Optional.of(
        toImportable(
            product,
            deepest == null ? null : deepest.path("name").asText(),
            deepest == null ? null : deepest.path("id").asText()));
  }

  /** When the held snapshot was taken; empty until the first successful crawl. */
  public synchronized Instant snapshotTakenAt() {
    return snapshotTakenAt;
  }

  private List<ImportableProduct> crawl() {
    JsonNode index = parse(transport.get(CATEGORIES_URL));
    List<ImportableProduct> found = new ArrayList<>();
    for (JsonNode root : index.path("results")) {
      for (JsonNode subcategory : root.path("categories")) {
        int id = subcategory.path("id").asInt();
        String shelfName = subcategory.path("name").asText();
        try {
          collectProducts(
              parse(transport.get(CATEGORIES_URL + id + "/")),
              shelfName,
              String.valueOf(id),
              found);
        } catch (StoreCatalogUnavailableException ex) {
          // One shelf out of 151 is not worth failing the import for: a partial
          // catalogue still finds most foods, and the alternative makes every
          // import depend on the least reliable corner of their API.
          log.warn("Mercadona: no se pudo leer la subcategoría {} ({})", id, ex.getMessage());
        }
      }
    }
    return List.copyOf(found);
  }

  /** Products hang off a third level of nesting, one per shelf within the subcategory. */
  private static void collectProducts(
      JsonNode subcategory,
      String shelfName,
      String shelfExternalId,
      List<ImportableProduct> into) {
    for (JsonNode shelf : subcategory.path("categories")) {
      for (JsonNode product : shelf.path("products")) {
        into.add(toImportable(product, shelfName, shelfExternalId));
      }
    }
  }

  private static ImportableProduct toImportable(
      JsonNode product, String shelfName, String shelfExternalId) {
    JsonNode prices = product.path("price_instructions");
    String packagingText = packaging(product, prices);
    Optional<ParsedPackage> parsedPackage = resolvePackage(packagingText, prices);
    return new ImportableProduct(
        product.path("id").asText(),
        product.path("display_name").asText(),
        packagingText,
        // Absent, not zero: a listing with no price is one that cannot be
        // ordered today, which is a different fact from a free product.
        prices.path("unit_price").isMissingNode() || prices.path("unit_price").isNull()
            ? null
            : new BigDecimal(prices.path("unit_price").asText()),
        product.path("share_url").asText(null),
        product.path("ean").asText(null),
        shelfName,
        shelfExternalId,
        parsedPackage.map(ParsedPackage::amount).orElse(null),
        parsedPackage.map(ParsedPackage::unit).orElse(null),
        // Absent means listed: a product that says nothing about it is one the shop is selling.
        product.path("published").asBoolean(true),
        product.path("thumbnail").asText(null));
  }

  /**
   * The package size as a normalised {@code (amount, unit)} pair, or empty when the shop states
   * none.
   *
   * <p>Reads {@code price_instructions.unit_size} + {@code size_format} first (normalising the unit
   * to uppercase so it matches the catalog and admin form vocabulary, and guaranteeing both-or-none
   * per {@code chk_store_product_package}). When either structured field is missing, falls back to
   * parsing single-package {@code packaging} labels such as «Botella 1 l», «Paquete 0.2 kg» or
   * «Pieza 0.45 kg».
   */
  private static Optional<ParsedPackage> resolvePackage(String packagingText, JsonNode prices) {
    JsonNode size = prices.path("unit_size");
    String rawAmount = size.isMissingNode() || size.isNull() ? null : size.asText();
    String rawUnit = prices.path("size_format").asText(null);
    Optional<ParsedPackage> structured = PackageSizeParser.fromAmountAndUnit(rawAmount, rawUnit);
    if (structured.isPresent()) {
      return structured;
    }
    return PackageSizeParser.parse(packagingText);
  }

  private static String packaging(JsonNode product, JsonNode prices) {
    String container = product.path("packaging").asText(null);
    JsonNode size = prices.path("unit_size");
    String format = prices.path("size_format").asText(null);
    if (size.isMissingNode() || size.isNull() || format == null) {
      return container;
    }
    String amount = trimTrailingZero(size.asDouble());
    return container == null ? amount + " " + format : container + " " + amount + " " + format;
  }

  private static String trimTrailingZero(double value) {
    return value == Math.rint(value) ? String.valueOf((long) value) : String.valueOf(value);
  }

  private static JsonNode parse(String body) {
    try {
      return MAPPER.readTree(body);
    } catch (JsonProcessingException ex) {
      throw new StoreCatalogUnavailableException("Mercadona respondió algo que no es JSON", ex);
    }
  }
}
