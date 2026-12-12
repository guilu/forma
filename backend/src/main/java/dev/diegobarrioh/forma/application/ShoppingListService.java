package dev.diegobarrioh.forma.application;

import dev.diegobarrioh.forma.domain.FoodLookup;
import dev.diegobarrioh.forma.domain.PantryItem;
import dev.diegobarrioh.forma.domain.ShoppingList;
import dev.diegobarrioh.forma.domain.ShoppingListItem;
import dev.diegobarrioh.forma.domain.ShoppingListSource;
import dev.diegobarrioh.forma.domain.ShoppingListStatus;
import dev.diegobarrioh.forma.domain.ShoppingListUncoveredItem;
import dev.diegobarrioh.forma.domain.ShoppingUnit;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Caso de uso de aplicación para la lista de la compra semanal (FOR-39, FOR-109, issue #321).
 *
 * <p>Orquesta la lectura y las escrituras de la lista activa por propietario ({@link
 * CurrentUserProvider}, ADR-012) delegando las reglas específicas en piezas enfocadas:
 *
 * <ul>
 *   <li>{@link ShoppingListPlanBuilder}: construye los artículos, usos y avisos no cubiertos a
 *       partir de los días resueltos del plan activo.
 *   <li>{@link PantryWeekCloser}: cierra la semana anterior y arrastra sobrantes a la despensa.
 *   <li>{@link ShoppingListStalenessPolicy}: decide si la lista ha quedado desfasada.
 *   <li>{@link ShoppingListEntryMapper}: proyecta los artículos guardados a {@link
 *       ShoppingListView.Entry} con precios en vivo, frescura y disponibilidad.
 * </ul>
 */
@Service
public class ShoppingListService {

  private final ShoppingListRepository listRepository;
  private final ShoppingProductRepository productRepository;
  private final ShoppingBudgetService budgetService;
  private final CurrentUserProvider currentUserProvider;
  private final StoreProductRepository storeProductRepository;
  private final PlannedWeekSource plannedWeek;
  private final FoodLookup foodLookup;
  private final Clock clock;
  private final FoodCatalogRepository foodCatalogRepository;
  private final PantryRepository pantryRepository;
  private final PantryWeekCloser pantryWeekCloser;
  private final ShoppingListPlanBuilder planBuilder = new ShoppingListPlanBuilder();
  private final ShoppingListStalenessPolicy stalenessPolicy = new ShoppingListStalenessPolicy();
  private final ShoppingListEntryMapper entryMapper = new ShoppingListEntryMapper();
  private final ShoppingListManualItemResolver manualItemResolver =
      new ShoppingListManualItemResolver();
  private final int priceStaleAfterDays;

  public ShoppingListService(
      ShoppingListRepository listRepository,
      ShoppingProductRepository productRepository,
      ShoppingBudgetService budgetService,
      CurrentUserProvider currentUserProvider,
      StoreProductRepository storeProductRepository,
      PlannedWeekSource plannedWeek,
      FoodLookup foodLookup,
      Clock clock,
      FoodCatalogRepository foodCatalogRepository,
      PantryRepository pantryRepository,
      PantryWeekCloser pantryWeekCloser,
      @Value("${forma.store-prices.stale-after-days:7}") int priceStaleAfterDays) {
    this.listRepository = Objects.requireNonNull(listRepository, "listRepository must not be null");
    this.productRepository =
        Objects.requireNonNull(productRepository, "productRepository must not be null");
    this.budgetService = Objects.requireNonNull(budgetService, "budgetService must not be null");
    this.currentUserProvider =
        Objects.requireNonNull(currentUserProvider, "currentUserProvider must not be null");
    this.storeProductRepository =
        Objects.requireNonNull(storeProductRepository, "storeProductRepository must not be null");
    this.plannedWeek = Objects.requireNonNull(plannedWeek, "plannedWeek must not be null");
    this.foodLookup = Objects.requireNonNull(foodLookup, "foodLookup must not be null");
    this.clock = Objects.requireNonNull(clock, "clock must not be null");
    this.foodCatalogRepository =
        Objects.requireNonNull(foodCatalogRepository, "foodCatalogRepository must not be null");
    this.pantryRepository =
        Objects.requireNonNull(pantryRepository, "pantryRepository must not be null");
    this.pantryWeekCloser =
        Objects.requireNonNull(pantryWeekCloser, "pantryWeekCloser must not be null");
    this.priceStaleAfterDays = Math.max(0, priceStaleAfterDays);
  }

  /**
   * The caller's current week's checklist with resolved names, categories, link-outs and budget.
   */
  public ShoppingListView currentView() {
    UUID userId = currentUserProvider.currentUserId();
    Optional<ActiveShoppingList> current = listRepository.findActive(userId);
    if (current.isEmpty()) {
      return emptyWeek();
    }
    ActiveShoppingList active = current.get();

    List<StoredShoppingProduct> ownerProducts = productRepository.findAllByOwner(userId);
    List<CatalogStoreProduct> allStoreProducts = storeProductRepository.findAll(null);
    Map<String, StoredShoppingProduct> productsById = indexOwnerProducts(ownerProducts);
    Map<String, CatalogStoreProduct> storeProductsById = indexStoreProducts(allStoreProducts);
    Instant now = Instant.now(clock);

    var entries =
        entryMapper.toEntries(
            active.items(), productsById, storeProductsById, foodLookup, now, priceStaleAfterDays);

    Optional<PlannedWeekSource.PlanInfo> activePlan = plannedWeek.activePlanInfo(userId);
    String sourcePlanName = resolveSourcePlanName(userId, active, activePlan);
    boolean stale =
        stalenessPolicy.isStale(
            userId,
            active,
            activePlan,
            plannedWeek,
            LocalDate.now(clock),
            new ShoppingListStalenessPolicy.CatalogCheck(
                planBuilder,
                () ->
                    new ShoppingListPlanBuilder.Catalog(
                        allStoreProducts, ownerProducts, foodsById()),
                () -> pantryByFood(userId)));

    return new ShoppingListView(
        active.weekStartDate(),
        active.status(),
        entries,
        budgetService.budgetFor(active.toDomain()),
        active.generatedAt(),
        active.source(),
        active.sourcePlanId(),
        sourcePlanName,
        stale,
        entryMapper.annotateUncovered(active.uncovered(), active.items()));
  }

  private String resolveSourcePlanName(
      UUID userId, ActiveShoppingList active, Optional<PlannedWeekSource.PlanInfo> activePlan) {
    if (active.source() != ShoppingListSource.PLAN || active.sourcePlanId() == null) {
      return null;
    }
    if (activePlan.isPresent() && activePlan.get().id().equals(active.sourcePlanId())) {
      return activePlan.get().name();
    }
    return plannedWeek
        .planInfo(userId, active.sourcePlanId())
        .map(PlannedWeekSource.PlanInfo::name)
        .orElse(null);
  }

  /**
   * The week of somebody who has no list yet. Returns an empty week instead of 404 so the UI shows
   * its empty state with the generate action.
   */
  private ShoppingListView emptyWeek() {
    Instant now = Instant.now(clock);
    LocalDate monday = LocalDate.ofInstant(now, clock.getZone()).with(DayOfWeek.MONDAY);
    ShoppingList empty = new ShoppingList(monday, ShoppingListStatus.ACTIVE, List.of(), null, now);
    return new ShoppingListView(
        monday,
        ShoppingListStatus.ACTIVE,
        List.of(),
        budgetService.budgetFor(empty),
        null,
        null,
        null,
        null,
        false,
        List.of());
  }

  /**
   * Toggles an item's checked state.
   *
   * @throws NotFoundException if no item has the given id
   */
  public StoredShoppingListItem setChecked(String itemId, boolean checked) {
    return listRepository
        .setChecked(currentUserProvider.currentUserId(), itemId, checked)
        .orElseThrow(() -> new NotFoundException("No existe el artículo: " + itemId));
  }

  /**
   * Rebuilds the active list from the active nutrition plan when it yields food items ({@link
   * ShoppingListPlanBuilder}), otherwise from the user's catalog products. Closes an earlier plan
   * week into pantry stock once per week transition ({@link PantryWeekCloser}) while keeping
   * same-week regenerations idempotent and preserving already-checked purchases.
   */
  @Transactional
  public ShoppingListView regenerate() {
    UUID userId = currentUserProvider.currentUserId();
    // Siembra referencias al catálogo compartido para que una cuenta nueva no genere siempre vacío.
    List<CatalogStoreProduct> allStoreProducts = storeProductRepository.findAll(null);
    Map<String, CatalogStoreProduct> catalogStoreProducts = indexStoreProducts(allStoreProducts);
    productRepository.addMissingCatalogReferences(
        userId, List.copyOf(catalogStoreProducts.keySet()));

    Instant generatedAt = Instant.now(clock).truncatedTo(ChronoUnit.MICROS);
    LocalDate today = LocalDate.ofInstant(generatedAt, clock.getZone());
    LocalDate weekStartDate = today.with(DayOfWeek.MONDAY);

    Optional<ActiveShoppingList> previousList = listRepository.findActive(userId);
    List<StoredShoppingProduct> ownerProducts = productRepository.findAllByOwner(userId);
    Map<String, CatalogFood> foodsById = foodsById();
    previousList.ifPresent(
        previous ->
            pantryWeekCloser.closeIfNeeded(
                userId,
                previous,
                weekStartDate,
                generatedAt,
                new PantryWeekCloser.Catalog(
                    foodsById, indexOwnerProducts(ownerProducts), catalogStoreProducts)));
    Map<String, Integer> checkedThisWeek =
        previousList
            .filter(previous -> previous.weekStartDate().equals(weekStartDate))
            .map(ShoppingListService::checkedQuantitiesByProduct)
            .orElse(Map.of());

    Map<String, PantryItem> pantryByFood = pantryByFood(userId);
    Optional<PlannedWeekSource.ActivePlanWeek> activePlanWeek =
        plannedWeek.activePlanWeek(userId, today);
    ShoppingListPlanBuilder.Result fromPlan =
        activePlanWeek
            .map(
                week ->
                    planBuilder.build(
                        week.days(),
                        new ShoppingListPlanBuilder.Catalog(
                            allStoreProducts, ownerProducts, foodsById),
                        pantryByFood,
                        weekStartDate))
            .orElse(ShoppingListPlanBuilder.Result.EMPTY);
    boolean usedPlan = !fromPlan.isEmpty();
    ShoppingListSource source = usedPlan ? ShoppingListSource.PLAN : ShoppingListSource.CATALOG;
    UUID sourcePlanId = usedPlan ? activePlanWeek.orElseThrow().plan().id() : null;
    List<ShoppingListUncoveredItem> uncovered = usedPlan ? fromPlan.uncovered() : List.of();
    String catalogFingerprint = usedPlan ? fromPlan.catalogFingerprint() : null;
    List<ShoppingListItem> freshItems =
        usedPlan ? fromPlan.items() : catalogFallbackItems(ownerProducts, catalogStoreProducts);
    freshItems = keepCheckedFromSameWeek(freshItems, checkedThisWeek);
    List<ShoppingListItem> survivingManuals =
        manualItemResolver.survivingManualItems(previousList, weekStartDate);
    if (!survivingManuals.isEmpty()) {
      List<ShoppingListItem> combined =
          new ArrayList<>(freshItems.size() + survivingManuals.size());
      combined.addAll(freshItems);
      combined.addAll(survivingManuals);
      freshItems = combined;
    }
    listRepository
        .regenerate(
            userId,
            freshItems,
            weekStartDate,
            generatedAt,
            source,
            sourcePlanId,
            uncovered,
            catalogFingerprint)
        .orElseThrow(() -> new NotFoundException("No hay lista de compra activa"));
    return currentView();
  }

  private static List<ShoppingListItem> catalogFallbackItems(
      List<StoredShoppingProduct> ownerProducts,
      Map<String, CatalogStoreProduct> catalogStoreProducts) {
    return ownerProducts.stream()
        .filter(product -> isAvailableProduct(product, catalogStoreProducts))
        .map(
            product ->
                new ShoppingListItem(
                    product.id(),
                    1,
                    product.product().estimatedPriceEur(),
                    false,
                    ShoppingUnit.UD,
                    null))
        .toList();
  }

  /**
   * Lo marcado como comprado en la lista de esta misma semana, por producto y cantidad. Regenerar a
   * mitad de semana no debe perder lo ya comprado porque el cierre solo cuenta artículos marcados.
   */
  private static Map<String, Integer> checkedQuantitiesByProduct(ActiveShoppingList list) {
    Map<String, Integer> checked = new HashMap<>();
    for (StoredShoppingListItem stored : list.items()) {
      if (!stored.item().isManual()
          && stored.item().productId() != null
          && stored.item().checked()
          && stored.item().quantity() > 0) {
        checked.merge(stored.item().productId(), stored.item().quantity(), Integer::sum);
      }
    }
    return checked;
  }

  /**
   * Conserva la marca de comprado de un artículo regenerado en la misma semana cuando su producto
   * ya estaba marcado y la nueva cantidad no supera la comprada.
   */
  private static List<ShoppingListItem> keepCheckedFromSameWeek(
      List<ShoppingListItem> items, Map<String, Integer> checkedThisWeek) {
    if (checkedThisWeek.isEmpty()) {
      return items;
    }
    return items.stream()
        .map(
            item -> {
              Integer bought = checkedThisWeek.get(item.productId());
              return bought != null && item.quantity() > 0 && item.quantity() <= bought
                  ? item.withChecked(true)
                  : item;
            })
        .toList();
  }

  /**
   * Añade un artículo manual (producto de tienda, alimento o texto libre) a la lista activa del
   * usuario, creándola para la semana en curso si todavía no existe (issue #324).
   */
  @Transactional
  public ShoppingListView addManualItem(AddManualShoppingItem command) {
    UUID userId = currentUserProvider.currentUserId();
    List<CatalogStoreProduct> allStoreProducts = storeProductRepository.findAll(null);
    List<String> toEnsure = manualItemResolver.storeProductIdsToEnsure(command, allStoreProducts);
    if (!toEnsure.isEmpty()) {
      productRepository.addMissingCatalogReferences(userId, toEnsure);
    }
    List<StoredShoppingProduct> ownerProducts = productRepository.findAllByOwner(userId);
    ShoppingListItem manualItem =
        manualItemResolver.resolve(
            command,
            new ShoppingListPlanBuilder.Catalog(allStoreProducts, ownerProducts, foodsById()));

    Instant now = Instant.now(clock).truncatedTo(ChronoUnit.MICROS);
    LocalDate weekStartDate = LocalDate.ofInstant(now, clock.getZone()).with(DayOfWeek.MONDAY);
    listRepository.addItem(userId, manualItem, weekStartDate, now);
    return currentView();
  }

  /**
   * Edits an item's quantity, recalculating {@code estimatedCostEur} from the product's current
   * stored {@code estimatedPriceEur} (or keeping it null for free-text / unpriced manual items).
   *
   * @throws NotFoundException if no item has the given id, or if a plan item's product id no longer
   *     resolves
   */
  public StoredShoppingListItem updateQuantity(String itemId, int quantity) {
    UUID userId = currentUserProvider.currentUserId();
    StoredShoppingListItem existing =
        listRepository
            .findItem(userId, itemId)
            .orElseThrow(() -> new NotFoundException("No existe el artículo: " + itemId));

    BigDecimal newCost;
    if (existing.item().isManual()) {
      newCost =
          manualItemResolver.recalculateManualCost(
              existing.item(),
              quantity,
              productsById(userId),
              indexStoreProducts(storeProductRepository.findAll(null)));
    } else {
      StoredShoppingProduct product = productsById(userId).get(existing.item().productId());
      if (product == null) {
        throw new NotFoundException(
            "El producto del artículo ya no existe: " + existing.item().productId());
      }
      newCost =
          product.product().estimatedPriceEur() == null
              ? null
              : product
                  .product()
                  .estimatedPriceEur()
                  .multiply(BigDecimal.valueOf(quantity))
                  .setScale(2, RoundingMode.HALF_UP);
    }

    return listRepository
        .updateQuantity(userId, itemId, quantity, newCost)
        .orElseThrow(() -> new NotFoundException("No existe el artículo: " + itemId));
  }

  /** Removes an item from the caller's active list (e.g. already available in pantry). */
  public void deleteItem(String itemId) {
    if (!listRepository.deleteItem(currentUserProvider.currentUserId(), itemId)) {
      throw new NotFoundException("No existe el artículo: " + itemId);
    }
  }

  private Map<String, CatalogFood> foodsById() {
    return foodCatalogRepository.findAll().stream()
        .collect(Collectors.toMap(CatalogFood::id, food -> food, (a, b) -> a));
  }

  private static Map<String, CatalogStoreProduct> indexStoreProducts(
      List<CatalogStoreProduct> storeProducts) {
    return storeProducts.stream()
        .collect(Collectors.toMap(CatalogStoreProduct::id, sp -> sp, (a, b) -> a));
  }

  private Map<String, PantryItem> pantryByFood(UUID userId) {
    Map<String, PantryItem> byFood = new HashMap<>();
    for (StoredPantryItem stored : pantryRepository.findAllByOwner(userId)) {
      byFood.put(stored.item().foodId(), stored.item());
    }
    return byFood;
  }

  private Map<String, StoredShoppingProduct> productsById(UUID userId) {
    return indexOwnerProducts(productRepository.findAllByOwner(userId));
  }

  private static Map<String, StoredShoppingProduct> indexOwnerProducts(
      List<StoredShoppingProduct> ownerProducts) {
    return ownerProducts.stream()
        .collect(Collectors.toMap(StoredShoppingProduct::id, stored -> stored));
  }

  private static boolean isAvailableProduct(
      StoredShoppingProduct product, Map<String, CatalogStoreProduct> storeProductsById) {
    String storeProductId = product.product().storeProductId();
    if (storeProductId == null) {
      return true;
    }
    CatalogStoreProduct sp = storeProductsById.get(storeProductId);
    return sp == null || sp.available();
  }
}
