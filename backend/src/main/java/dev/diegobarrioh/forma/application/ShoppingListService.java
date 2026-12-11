package dev.diegobarrioh.forma.application;

import dev.diegobarrioh.forma.domain.FoodLookup;
import dev.diegobarrioh.forma.domain.PantryItem;
import dev.diegobarrioh.forma.domain.ShoppingList;
import dev.diegobarrioh.forma.domain.ShoppingListItem;
import dev.diegobarrioh.forma.domain.ShoppingListSource;
import dev.diegobarrioh.forma.domain.ShoppingListStatus;
import dev.diegobarrioh.forma.domain.ShoppingListUncoveredItem;
import dev.diegobarrioh.forma.domain.ShoppingUnit;
import dev.diegobarrioh.forma.domain.StorePriceFreshness;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Application use case for the weekly shopping list checklist (FOR-39) and its FOR-109 write
 * commands.
 *
 * <p>Reads the active list via {@link ShoppingListRepository}, resolves product names, categories
 * (FOR-106) and link-out URLs (FOR-109) from the FOR-36 {@link ShoppingProductRepository}, and
 * computes the budget via {@link ShoppingBudgetService} (FOR-38) into a single {@link
 * ShoppingListView}. Also toggles an item's checked state, regenerates the list, and edits an
 * item's quantity. An absent list or unknown item yields {@link NotFoundException} → 404. An item
 * whose product id no longer resolves falls back to the raw id as its name and {@link
 * ShoppingCategory#OTROS} as its category (no crash). The entry's line cost is likewise derived
 * live from the product's current {@code estimatedPriceEur} × quantity (mirroring {@link
 * #updateQuantity} and {@link dev.diegobarrioh.forma.domain.ShoppingBudgetCalculator}) so an edited
 * product price is reflected immediately instead of the stored snapshot going stale; falling back
 * to that stored snapshot only when the product no longer resolves.
 *
 * <p>Real multi-user auth (FOR-145c, ADR-012, migration V33): this "gap table" service had ZERO
 * owner-scoping before this slice. Every use case now resolves the caller's account id via {@link
 * CurrentUserProvider} and passes it to both {@link ShoppingListRepository} and {@link
 * ShoppingProductRepository} on every call. {@code shopping_list_items} has no {@code user_id} of
 * its own — item operations are scoped through their owning list's {@code user_id}.
 *
 * <p><strong>Where a list comes from (FOR-192):</strong> regenerate now seeds the caller's own
 * product entries from the global {@code store_product} catalog before rebuilding, so a list is
 * built by REFERENCE to shared reference data rather than from whatever each account happened to
 * type in. Entries the account already has are untouched, including any price it overrode.
 *
 * <p><strong>Regenerate (FOR-109):</strong> when an active nutrition plan resolves to food items,
 * regeneration aggregates their required grams and asks for enough whole catalog packages to cover
 * them, recording {@link ShoppingListSource#PLAN} and the plan's id. A plan with no resolvable food
 * items (or no active plan) falls back to the full product catalog ({@link
 * ShoppingListSource#CATALOG}): one item per product, quantity 1 and the product's current
 * estimated price. In either path checked state resets, {@code status} stays unchanged, {@code
 * weekStartDate} moves to the Monday of the {@link Clock}'s current week (the same date used to
 * select the plan's week), and the items plus {@code generatedAt} are replaced.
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
  private final int priceStaleAfterDays;

  public ShoppingListService(
      ShoppingListRepository listRepository,
      ShoppingProductRepository productRepository,
      ShoppingBudgetService budgetService,
      CurrentUserProvider currentUserProvider,
      StoreProductRepository storeProductRepository,
      PlannedWeekSource plannedWeek) {
    this(
        listRepository,
        productRepository,
        budgetService,
        currentUserProvider,
        storeProductRepository,
        plannedWeek,
        foodId -> Optional.empty(),
        Clock.systemDefaultZone(),
        null,
        null);
  }

  public ShoppingListService(
      ShoppingListRepository listRepository,
      ShoppingProductRepository productRepository,
      ShoppingBudgetService budgetService,
      CurrentUserProvider currentUserProvider,
      StoreProductRepository storeProductRepository,
      PlannedWeekSource plannedWeek,
      FoodLookup foodLookup) {
    this(
        listRepository,
        productRepository,
        budgetService,
        currentUserProvider,
        storeProductRepository,
        plannedWeek,
        foodLookup,
        Clock.systemDefaultZone(),
        null,
        null);
  }

  public ShoppingListService(
      ShoppingListRepository listRepository,
      ShoppingProductRepository productRepository,
      ShoppingBudgetService budgetService,
      CurrentUserProvider currentUserProvider,
      StoreProductRepository storeProductRepository,
      PlannedWeekSource plannedWeek,
      FoodLookup foodLookup,
      Clock clock) {
    this(
        listRepository,
        productRepository,
        budgetService,
        currentUserProvider,
        storeProductRepository,
        plannedWeek,
        foodLookup,
        clock,
        null,
        null);
  }

  public ShoppingListService(
      ShoppingListRepository listRepository,
      ShoppingProductRepository productRepository,
      ShoppingBudgetService budgetService,
      CurrentUserProvider currentUserProvider,
      StoreProductRepository storeProductRepository,
      PlannedWeekSource plannedWeek,
      FoodLookup foodLookup,
      Clock clock,
      FoodCatalogRepository foodCatalogRepository) {
    this(
        listRepository,
        productRepository,
        budgetService,
        currentUserProvider,
        storeProductRepository,
        plannedWeek,
        foodLookup,
        clock,
        foodCatalogRepository,
        null);
  }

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
      PantryRepository pantryRepository) {
    this(
        listRepository,
        productRepository,
        budgetService,
        currentUserProvider,
        storeProductRepository,
        plannedWeek,
        foodLookup,
        clock,
        foodCatalogRepository,
        pantryRepository,
        StorePriceFreshness.DEFAULT_STALE_AFTER_DAYS);
  }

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
      int priceStaleAfterDays) {
    this(
        listRepository,
        productRepository,
        budgetService,
        currentUserProvider,
        storeProductRepository,
        plannedWeek,
        foodLookup,
        clock,
        foodCatalogRepository,
        pantryRepository,
        pantryRepository == null ? null : new PantryWeekCloser(pantryRepository),
        priceStaleAfterDays);
  }

  @Autowired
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
    this.listRepository = listRepository;
    this.productRepository = productRepository;
    this.budgetService = budgetService;
    this.currentUserProvider = currentUserProvider;
    this.storeProductRepository = storeProductRepository;
    this.plannedWeek = plannedWeek;
    this.foodLookup = foodLookup;
    this.clock = clock;
    this.foodCatalogRepository = foodCatalogRepository;
    this.pantryRepository = pantryRepository;
    this.pantryWeekCloser = pantryWeekCloser;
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

    Map<String, StoredShoppingProduct> productsById = productsById(userId);
    Map<String, CatalogStoreProduct> storeProductsById = storeProductsById();
    Instant now = Instant.now(clock);

    var entries =
        entryMapper.toEntries(
            active.items(), productsById, storeProductsById, foodLookup, now, priceStaleAfterDays);

    Optional<PlannedWeekSource.PlanInfo> activePlan = plannedWeek.activePlanInfo(userId);
    String sourcePlanName = resolveSourcePlanName(userId, active, activePlan);
    boolean stale =
        stalenessPolicy.isStale(userId, active, activePlan, plannedWeek, LocalDate.now(clock));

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
        active.uncovered());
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
   * The week of somebody who has no list yet.
   *
   * <p>Not a 404, and the difference matters on screen: a missing resource made the page show "no
   * se pudo cargar", which said something had broken when nothing had. An account simply has no
   * list until it generates one — an ordinary state, and one the screen already has an empty state
   * for, with the button that fixes it.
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
   * Rebuilds the active list from the active nutrition plan when it yields food items, otherwise
   * from the current product catalog. Resets checked state, updates {@code weekStartDate} to the
   * Monday of the {@link Clock}'s current week (the exact same date used to select the plan's
   * week), records the source ({@code PLAN} or {@code CATALOG}) and stamps a new {@code
   * generatedAt}. An empty product catalog produces a valid, empty list (spec edge case). An
   * account without an active list gets one created.
   *
   * <p><strong>Despensa, cierre de semana e idempotencia (issue #307):</strong>
   *
   * <ul>
   *   <li>Si ya existía una lista de plan de una semana <em>estrictamente anterior</em> ({@code
   *       previous.weekStartDate().isBefore(weekStartDate)}), esta llamada cierra esa semana una
   *       sola vez dentro de la misma transacción: calcula el sobrante de cada alimento con {@link
   *       PantryCalculator#carryoverOnWeekClose} y actualiza {@code pantry_item} antes de guardar
   *       la nueva lista con {@code weekStartDate}.
   *   <li>Al regenerar de nuevo dentro de la <em>misma</em> semana ({@code
   *       previous.weekStartDate().equals(weekStartDate)}), la semana no se vuelve a cerrar y la
   *       despensa solo se lee, garantizando idempotencia estricta: regenerar varias veces la misma
   *       semana devuelve el mismo resultado sin descontar ni sumar dos veces.
   *   <li>Los gramos pedidos por el plan se reducen con las existencias no caducadas a {@code
   *       weekStartDate}; si quedan {@code <= 0}, el artículo entra con {@code quantity = 0}
   *       (cubierto por la despensa) conservando sus usos (#304) y su coste de consumo semanal.
   * </ul>
   */
  @Transactional
  public ShoppingListView regenerate() {
    UUID userId = currentUserProvider.currentUserId();
    // The account's entries come from the shared catalog (FOR-192): give it one
    // for every catalog product it does not have yet, then rebuild from its own
    // entries as before. A new account owns nothing, so without this step it
    // would regenerate into an empty list for ever.
    //
    // Every chain at once, because there is nowhere yet to record which
    // supermarket a person shops at. When that preference exists this is the
    // line that reads it.
    List<CatalogStoreProduct> allStoreProducts = allStoreProducts();
    Map<String, CatalogStoreProduct> catalogStoreProducts = indexStoreProducts(allStoreProducts);
    List<String> catalogIds = List.copyOf(catalogStoreProducts.keySet());
    productRepository.addMissingCatalogReferences(userId, catalogIds);

    Instant generatedAt = Instant.now(clock).truncatedTo(ChronoUnit.MICROS);
    LocalDate today = LocalDate.ofInstant(generatedAt, clock.getZone());
    LocalDate weekStartDate = today.with(DayOfWeek.MONDAY);

    Optional<ActiveShoppingList> previousList = listRepository.findActive(userId);
    List<StoredShoppingProduct> ownerProducts = productRepository.findAllByOwner(userId);
    Map<String, CatalogFood> foodsById = foodsById();
    if (pantryWeekCloser != null && previousList.isPresent()) {
      pantryWeekCloser.closeIfNeeded(
          userId,
          previousList.get(),
          weekStartDate,
          generatedAt,
          new PantryWeekCloser.Catalog(
              foodsById, indexOwnerProducts(ownerProducts), catalogStoreProducts));
    }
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
    List<ShoppingListItem> freshItems =
        usedPlan
            ? fromPlan.items()
            : ownerProducts.stream()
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
    freshItems = keepCheckedFromSameWeek(freshItems, checkedThisWeek);
    listRepository
        .regenerate(userId, freshItems, weekStartDate, generatedAt, source, sourcePlanId, uncovered)
        .orElseThrow(() -> new NotFoundException("No hay lista de compra activa"));
    return currentView();
  }

  /**
   * Lo marcado como comprado en la lista de esta misma semana, por producto y cantidad.
   *
   * <p>Regenerar a mitad de semana no debe perder lo que ya se compró: lo marcado es lo único que
   * el cierre de semana cuenta como comprado (#307), así que perderlo vaciaría la despensa.
   */
  private static Map<String, Integer> checkedQuantitiesByProduct(ActiveShoppingList list) {
    Map<String, Integer> checked = new HashMap<>();
    for (StoredShoppingListItem stored : list.items()) {
      if (stored.item().checked() && stored.item().quantity() > 0) {
        checked.merge(stored.item().productId(), stored.item().quantity(), Integer::sum);
      }
    }
    return checked;
  }

  /**
   * Conserva la marca de comprado de un artículo regenerado en la misma semana cuando su producto
   * ya estaba marcado y la nueva cantidad no supera la comprada. Si ahora hace falta más, queda sin
   * marcar: pedir de nuevo es el lado seguro, y la despensa a lo sumo se queda corta, nunca larga.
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
   * Edits an item's quantity, recalculating {@code estimatedCostEur} from the product's current
   * stored {@code estimatedPriceEur} (mirrors {@link
   * dev.diegobarrioh.forma.domain.ShoppingBudgetCalculator}, which uses the same field for its
   * price × quantity math). Editing to the item's current quantity is idempotent — it simply
   * recomputes the same cost.
   *
   * @throws NotFoundException if no item has the given id, or if the item's product id no longer
   *     resolves (rejected rather than fabricating a cost from nothing, per spec edge case)
   */
  public StoredShoppingListItem updateQuantity(String itemId, int quantity) {
    UUID userId = currentUserProvider.currentUserId();
    StoredShoppingListItem existing =
        listRepository
            .findItem(userId, itemId)
            .orElseThrow(() -> new NotFoundException("No existe el artículo: " + itemId));

    StoredShoppingProduct product = productsById(userId).get(existing.item().productId());
    if (product == null) {
      throw new NotFoundException(
          "El producto del artículo ya no existe: " + existing.item().productId());
    }

    BigDecimal newCost =
        product.product().estimatedPriceEur() == null
            ? null
            : product
                .product()
                .estimatedPriceEur()
                .multiply(BigDecimal.valueOf(quantity))
                .setScale(2, RoundingMode.HALF_UP);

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
    if (foodCatalogRepository == null) {
      return Map.of();
    }
    return foodCatalogRepository.findAll().stream()
        .collect(Collectors.toMap(CatalogFood::id, food -> food, (a, b) -> a));
  }

  private List<CatalogStoreProduct> allStoreProducts() {
    if (storeProductRepository == null) {
      return List.of();
    }
    return storeProductRepository.findAll(null);
  }

  private Map<String, CatalogStoreProduct> storeProductsById() {
    return indexStoreProducts(allStoreProducts());
  }

  private static Map<String, CatalogStoreProduct> indexStoreProducts(
      List<CatalogStoreProduct> storeProducts) {
    return storeProducts.stream()
        .collect(Collectors.toMap(CatalogStoreProduct::id, sp -> sp, (a, b) -> a));
  }

  private Map<String, PantryItem> pantryByFood(UUID userId) {
    if (pantryRepository == null) {
      return Map.of();
    }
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
