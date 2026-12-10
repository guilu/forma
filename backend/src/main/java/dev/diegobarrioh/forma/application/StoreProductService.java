package dev.diegobarrioh.forma.application;

import dev.diegobarrioh.forma.domain.PackageSizeParser;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * Application use cases for the global store product catalog (FOR-191).
 *
 * <p>Same shape as {@link CatalogFoodService}: a thin service over its repository, with the writes
 * gated to admins at the delivery edge. The catalog is shared by every account — nothing here takes
 * a user id, and nothing here is scoped by one.
 */
@Service
public class StoreProductService {

  private final StoreProductRepository repository;
  private final List<StoreCatalogSource> sources;
  private final StoreRepository stores;
  private final StoreCategoryRepository aisles;
  private final Clock clock;

  public StoreProductService(
      StoreProductRepository repository,
      List<StoreCatalogSource> sources,
      StoreRepository stores,
      StoreCategoryRepository aisles) {
    this(repository, sources, stores, aisles, Clock.systemDefaultZone());
  }

  @Autowired
  public StoreProductService(
      StoreProductRepository repository,
      List<StoreCatalogSource> sources,
      StoreRepository stores,
      StoreCategoryRepository aisles,
      Clock clock) {
    this.repository = repository;
    this.sources = sources;
    this.stores = stores;
    this.aisles = aisles;
    this.clock = clock;
  }

  /** Catalog products, narrowed to one chain when {@code store} is given; all of them when null. */
  public List<CatalogStoreProduct> findAll(String store) {
    if (store != null) {
      requireKnownStore(store);
    }
    return repository.findAll(store);
  }

  /**
   * Catalog products that have a shop origin ({@code externalId}) backed by a registered {@link
   * StoreCatalogSource}, ordered oldest/never-synced first so an interrupted batch always refreshed
   * the stalest rows first (issue #318).
   */
  public List<CatalogStoreProduct> findRefreshable() {
    Set<String> supportedStores =
        sources.stream().map(StoreCatalogSource::store).collect(Collectors.toSet());
    return repository.findAll(null).stream()
        .filter(
            product ->
                product.externalId() != null
                    && !product.externalId().isBlank()
                    && supportedStores.contains(product.store()))
        .sorted(
            Comparator.comparing(
                    CatalogStoreProduct::lastSyncedAt,
                    Comparator.nullsFirst(Comparator.naturalOrder()))
                .thenComparing(CatalogStoreProduct::id))
        .toList();
  }

  /**
   * Refuses a chain that is not one of ours.
   *
   * <p>{@code store} used to be an enum, so Spring's converter answered a typo with a 400 before
   * anything else ran. It is a {@code store} row id since V45, so a typo would otherwise reach the
   * database: as a filter it would quietly return nothing, and as a write it would trip the foreign
   * key and surface as a 500. Both look like a bug in the wrong place. Checking here keeps the 400
   * and says which value was wrong.
   */
  /**
   * The shop's id for an aisle, as one of our {@code store_category} rows — or {@code null}.
   *
   * <p>Null in every case where the answer is not certain, and none of them is an error. Nobody has
   * to sync a shop's aisles before importing from it, so the row usually does not exist yet;
   * refusing the request over that would block a perfectly good import, and building the id anyway
   * would trip the foreign key and surface as a server error.
   *
   * <p>The store is checked too, not just the id. Two shops number their aisles independently, so
   * Mercadona's shelf 112 and Carrefour's shelf 112 are different shelves, and a product must never
   * borrow the wrong one because the numbers happened to match.
   */
  private String resolveAisle(String storeId, String aisleExternalId) {
    if (aisleExternalId == null || aisleExternalId.isBlank()) {
      return null;
    }
    String id = StoreCategoryTree.idFor(storeId, aisleExternalId);
    return aisles
        .find(id)
        .filter(aisle -> aisle.storeId().equals(storeId))
        .map(StoreCategory::id)
        .orElse(null);
  }

  private static final java.util.regex.Pattern MERCADONA_PRODUCT_URL =
      java.util.regex.Pattern.compile(
          "^https?://tienda\\.mercadona\\.es/product/([0-9]+(?:\\.[0-9]+)?)");

  private static String resolveExternalId(String store, String currentExternalId, String url) {
    if (currentExternalId != null && !currentExternalId.isBlank()) {
      return currentExternalId;
    }
    if (!"MERCADONA".equals(store) || url == null) {
      return currentExternalId;
    }
    var matcher = MERCADONA_PRODUCT_URL.matcher(url.trim());
    return matcher.find() ? matcher.group(1) : currentExternalId;
  }

  private void requireKnownStore(String store) {
    if (stores.find(store).isEmpty()) {
      throw new ValidationException("No existe la tienda: " + store);
    }
  }

  /** A single product by id; throws {@link NotFoundException} when no product has that id. */
  public CatalogStoreProduct getById(String id) {
    return repository
        .findById(id)
        .orElseThrow(() -> new NotFoundException("No existe el producto: " + id));
  }

  /**
   * Adds a product to the shared catalog (admin only).
   *
   * @throws ConflictException when the id is already taken — it is the catalog's stable handle, so
   *     it is never reassigned to a different product
   */
  public CatalogStoreProduct create(CatalogStoreProduct product) {
    return create(product, null);
  }

  /**
   * Adds a product to the shared catalog, filing it on the shop's own shelf when we know that shelf
   * (V46, admin only).
   *
   * @param aisleExternalId the SHOP's id for the aisle, as the suggestion reported it, or {@code
   *     null} for a product nobody imported
   */
  public CatalogStoreProduct create(CatalogStoreProduct product, String aisleExternalId) {
    if (repository.findById(product.id()).isPresent()) {
      throw new ConflictException("Ya existe un producto con el id: " + product.id());
    }
    requireKnownStore(product.store());
    validatePackage(product.packageAmount(), product.packageUnit());
    String normalizedUnit = PackageSizeParser.normalizeUnit(product.packageUnit());
    CatalogStoreProduct stored =
        new CatalogStoreProduct(
            product.id(),
            product.store(),
            product.name(),
            product.foodId(),
            product.packageSize(),
            product.priceEur(),
            product.url(),
            product.category(),
            product.notes(),
            product.externalId(),
            product.imageUrl(),
            resolveAisle(product.store(), aisleExternalId),
            product.ean(),
            product.packageAmount(),
            normalizedUnit,
            product.available(),
            product.lastSyncedAt(),
            product.brand());
    repository.insert(stored);
    return stored;
  }

  /**
   * Overwrites the product at {@code id} (admin only).
   *
   * <p>The path id wins over whatever the body carries: a rename through an edit would leave every
   * reference to the old id pointing at nothing.
   *
   * <p>The shop reference wins from the stored row for the same reason: {@code externalId} is where
   * the product came from, not something the form offers, and it is what {@link #refresh} is
   * offered on. A body that omits it is a form that never asked, so an edit leaves provenance
   * alone. The image is the opposite — it is on the form, so the body owns it, blank included.
   *
   * @throws NotFoundException when no product has that id
   */
  public CatalogStoreProduct update(String id, CatalogStoreProduct product) {
    CatalogStoreProduct current = getById(id);
    requireKnownStore(product.store());
    validatePackage(product.packageAmount(), product.packageUnit());
    String normalizedUnit = PackageSizeParser.normalizeUnit(product.packageUnit());
    String externalId = resolveExternalId(product.store(), current.externalId(), product.url());
    CatalogStoreProduct stored =
        new CatalogStoreProduct(
            id,
            product.store(),
            product.name(),
            product.foodId(),
            product.packageSize(),
            product.priceEur(),
            product.url(),
            product.category(),
            product.notes(),
            externalId,
            product.imageUrl(),
            // Owned by the shop, like the name and the price: an edit does not move a product to a
            // different shelf of Mercadona's, so the stored answer stands until a refresh.
            current.storeCategoryId(),
            // Barcode, availability and sync timestamp stay as the last sync left them; package
            // amount and unit ARE editable on the admin form (issue #306), including clearing both.
            current.ean(),
            product.packageAmount(),
            normalizedUnit,
            current.available(),
            current.lastSyncedAt(),
            // The brand is the one of these a person does type, so the body owns it, blank
            // included.
            product.brand());
    repository.update(stored);
    return stored;
  }

  private static void validatePackage(BigDecimal packageAmount, String packageUnit) {
    boolean hasAmount = packageAmount != null;
    boolean hasUnit = packageUnit != null && !packageUnit.isBlank();
    if (hasAmount != hasUnit) {
      throw new ValidationException(
          "Indica tanto la cantidad como la unidad del envase, o deja ambos vacíos");
    }
    if (hasAmount && packageAmount.signum() <= 0) {
      throw new ValidationException("La cantidad del envase debe ser mayor que cero");
    }
  }

  /**
   * Re-reads a product from the shop it was imported from and stores what the shop owns (FOR-195,
   * issue #318).
   *
   * <p>Name, package, price, link and photo are taken; the food link, the aisle and the notes stay
   * as the admin left them — see {@link CatalogStoreProduct#refreshedWith}. Prices move weekly and
   * curation does not.
   *
   * <p>When the shop explicitly reports that the product no longer exists (empty {@link Optional}),
   * the stored row keeps its curated data and last known price, is marked {@code available = false}
   * with {@code lastSyncedAt = now} so list generation excludes it, and {@link NotFoundException}
   * is still thrown to inform callers.
   *
   * @throws NotFoundException when no product has that id, when no source speaks for its chain, or
   *     when the shop no longer lists it
   * @throws ConflictException when the product was never imported: a row typed by hand has no shop
   *     behind it, and refreshing it against nothing is not a thing to do quietly
   * @throws StoreCatalogUnavailableException when the shop cannot be reached
   */
  public CatalogStoreProduct refresh(String id) {
    CatalogStoreProduct stored = getById(id);
    if (stored.externalId() == null) {
      throw new ConflictException("Este producto no se importó de ninguna tienda: " + id);
    }
    StoreCatalogSource source =
        sources.stream()
            .filter(candidate -> candidate.store().equals(stored.store()))
            .findFirst()
            .orElseThrow(
                () -> new NotFoundException("No hay catálogo disponible para: " + stored.store()));
    Instant now = Instant.now(clock);
    Optional<ImportableProduct> found = source.findByExternalId(stored.externalId());
    if (found.isEmpty()) {
      repository.update(stored.markedUnavailable(now));
      throw new NotFoundException("La tienda ya no lista este producto: " + stored.externalId());
    }
    ImportableProduct fresh = found.get();
    CatalogStoreProduct refreshed =
        stored
            .refreshedWith(fresh, now)
            .onShelf(resolveAisle(stored.store(), fresh.storeCategoryExternalId()));
    repository.update(refreshed);
    return refreshed;
  }

  /**
   * Removes the product at {@code id} (admin only).
   *
   * @throws NotFoundException when no product has that id, so a repeated delete says so instead of
   *     reporting success for a row that was never there
   */
  public void delete(String id) {
    if (!repository.delete(id)) {
      throw new NotFoundException("No existe el producto: " + id);
    }
  }
}
