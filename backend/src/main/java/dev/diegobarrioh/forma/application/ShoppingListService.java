package dev.diegobarrioh.forma.application;

import dev.diegobarrioh.forma.application.ShoppingListView.Entry;
import dev.diegobarrioh.forma.domain.FoodItem;
import dev.diegobarrioh.forma.domain.FoodLookup;
import dev.diegobarrioh.forma.domain.FoodShelfLife;
import dev.diegobarrioh.forma.domain.GroceryQuantityCalculator;
import dev.diegobarrioh.forma.domain.PantryCalculator;
import dev.diegobarrioh.forma.domain.PantryItem;
import dev.diegobarrioh.forma.domain.PantryItemSource;
import dev.diegobarrioh.forma.domain.ShoppingCategory;
import dev.diegobarrioh.forma.domain.ShoppingList;
import dev.diegobarrioh.forma.domain.ShoppingListItem;
import dev.diegobarrioh.forma.domain.ShoppingListItemUse;
import dev.diegobarrioh.forma.domain.ShoppingListSource;
import dev.diegobarrioh.forma.domain.ShoppingListStatus;
import dev.diegobarrioh.forma.domain.ShoppingListUncoveredItem;
import dev.diegobarrioh.forma.domain.ShoppingListUncoveredReason;
import dev.diegobarrioh.forma.domain.ShoppingUnit;
import dev.diegobarrioh.forma.domain.StorePriceFreshness;
import dev.diegobarrioh.forma.domain.StoreProductSelector;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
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
    Map<String, String> imageUrls = imageUrlsByProductOrFood(storeProductsById.values());
    Instant now = Instant.now(clock);

    var entries =
        active.items().stream()
            .map(stored -> toEntry(stored, productsById, storeProductsById, imageUrls, now))
            .toList();

    Optional<PlannedWeekSource.PlanInfo> activePlan = plannedWeek.activePlanInfo(userId);
    String sourcePlanName = resolveSourcePlanName(userId, active, activePlan);
    boolean stale = isStale(userId, active, activePlan);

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

  private boolean isStale(
      UUID userId, ActiveShoppingList active, Optional<PlannedWeekSource.PlanInfo> activePlan) {
    if (active.source() == ShoppingListSource.PLAN) {
      if (activePlan.isEmpty()) {
        return true;
      }
      PlannedWeekSource.PlanInfo current = activePlan.get();
      if (!current.id().equals(active.sourcePlanId())) {
        return true;
      }
      // Una semana nueva pide otra compra aunque nadie haya tocado el plan: en un plan de varias
      // semanas los días son otros, y en uno que se repite la lista sigue fechada en la pasada.
      if (!active.weekStartDate().equals(LocalDate.now(clock).with(DayOfWeek.MONDAY))) {
        return true;
      }
      return current.updatedAt() != null && current.updatedAt().isAfter(active.generatedAt());
    }
    if (activePlan.isEmpty()) {
      return false;
    }
    PlannedWeekSource.PlanInfo current = activePlan.get();
    if (current.updatedAt() != null && current.updatedAt().isAfter(active.generatedAt())) {
      return true;
    }
    LocalDate today = LocalDate.now(clock);
    return plannedWeek
        .activePlanWeek(userId, today)
        .map(week -> hasFoodIngredients(week.days()))
        .orElse(false);
  }

  private static boolean hasFoodIngredients(List<ResolvedDay> days) {
    for (ResolvedDay day : days) {
      for (ResolvedMeal meal : day.meals()) {
        for (ResolvedItem item : meal.items()) {
          for (ResolvedItem.IngredientNeed need : item.ingredients()) {
            if (need.foodId() != null && need.grams() > 0) {
              return true;
            }
          }
        }
      }
    }
    return false;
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
    Map<String, CatalogStoreProduct> catalogStoreProducts = storeProductsById();
    List<String> catalogIds = List.copyOf(catalogStoreProducts.keySet());
    productRepository.addMissingCatalogReferences(userId, catalogIds);

    Instant generatedAt = Instant.now(clock).truncatedTo(ChronoUnit.MICROS);
    LocalDate today = LocalDate.ofInstant(generatedAt, clock.getZone());
    LocalDate weekStartDate = today.with(DayOfWeek.MONDAY);

    Optional<ActiveShoppingList> previousList = listRepository.findActive(userId);
    if (pantryRepository != null) {
      previousList
          .filter(
              previous ->
                  previous.source() == ShoppingListSource.PLAN
                      && previous.weekStartDate().isBefore(weekStartDate))
          .ifPresent(previous -> closePreviousWeek(userId, previous, weekStartDate, generatedAt));
    }
    Map<String, Integer> checkedThisWeek =
        previousList
            .filter(previous -> previous.weekStartDate().equals(weekStartDate))
            .map(ShoppingListService::checkedQuantitiesByProduct)
            .orElse(Map.of());

    Map<String, PantryItem> pantryByFood = pantryByFood(userId);
    Optional<PlannedWeekSource.ActivePlanWeek> activePlanWeek =
        plannedWeek.activePlanWeek(userId, today);
    PlanBuild fromPlan =
        activePlanWeek
            .map(week -> buildFromPlanDays(userId, week.days(), weekStartDate, pantryByFood))
            .orElse(PlanBuild.EMPTY);
    boolean usedPlan = !fromPlan.items().isEmpty();
    ShoppingListSource source = usedPlan ? ShoppingListSource.PLAN : ShoppingListSource.CATALOG;
    UUID sourcePlanId = usedPlan ? activePlanWeek.orElseThrow().plan().id() : null;
    List<ShoppingListUncoveredItem> uncovered = usedPlan ? fromPlan.uncovered() : List.of();
    List<ShoppingListItem> freshItems =
        usedPlan
            ? fromPlan.items()
            : productRepository.findAllByOwner(userId).stream()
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

  private void closePreviousWeek(
      UUID userId, ActiveShoppingList previous, LocalDate nextWeekStartDate, Instant now) {
    // Si se saltó alguna semana sin regenerar, también se comió en ellas: se resta el consumo de
    // cada semana transcurrida, de modo que la despensa se queda corta antes que larga.
    long weeksElapsed =
        Math.max(1, ChronoUnit.WEEKS.between(previous.weekStartDate(), nextWeekStartDate));
    Map<String, PantryItem> existingPantry = pantryByFood(userId);
    Map<String, CatalogFood> foodsById = foodsById();
    Map<String, StoredShoppingProduct> productsById = productsById(userId);
    Map<String, CatalogStoreProduct> storeProductsById = storeProductsById();
    Set<String> processedFoods = new HashSet<>();

    for (StoredShoppingListItem stored : previous.items()) {
      ShoppingListItem item = stored.item();
      BigDecimal requiredGrams = item.requiredGrams();
      if (requiredGrams == null || requiredGrams.signum() <= 0) {
        continue;
      }
      String foodId = resolveFoodId(item, productsById, foodsById);
      if (foodId == null) {
        continue;
      }
      processedFoods.add(foodId);

      CatalogFood food = foodsById.get(foodId);
      BigDecimal unitWeight =
          food != null && food.unitWeightGrams() != null && food.unitWeightGrams().signum() > 0
              ? food.unitWeightGrams()
              : null;
      CatalogStoreProduct sp =
          resolveStoreProduct(item.productId(), productsById, storeProductsById);
      Optional<BigDecimal> packageGrams =
          sp == null
              ? Optional.empty()
              : GroceryQuantityCalculator.packageGrams(
                  sp.packageAmount(), sp.packageUnit(), unitWeight);
      FoodShelfLife shelfLife = food == null ? FoodShelfLife.unknown() : food.shelfLife();
      PantryItem existing = existingPantry.get(foodId);

      Optional<PantryItem> next =
          PantryCalculator.carryoverOnWeekClose(
              new PantryCalculator.WeekItemClosure(
                  foodId,
                  requiredGrams.multiply(BigDecimal.valueOf(weeksElapsed)),
                  item.quantity(),
                  item.checked(),
                  item.quantityCalculated(),
                  packageGrams,
                  existing,
                  shelfLife,
                  previous.weekStartDate(),
                  nextWeekStartDate));

      if (next.isPresent()) {
        pantryRepository.upsert(userId, next.get(), now);
      } else if (existing != null) {
        pantryRepository.deleteByOwnerAndFood(userId, foodId);
      }
    }

    // Limpia sobrantes automáticos caducados de alimentos que no aparecieron en la semana cerrada.
    for (Map.Entry<String, PantryItem> entry : existingPantry.entrySet()) {
      if (!processedFoods.contains(entry.getKey())
          && entry.getValue().source() == PantryItemSource.AUTO
          && entry.getValue().isExpiredOn(nextWeekStartDate)) {
        pantryRepository.deleteByOwnerAndFood(userId, entry.getKey());
      }
    }
  }

  private static String resolveFoodId(
      ShoppingListItem item,
      Map<String, StoredShoppingProduct> productsById,
      Map<String, CatalogFood> foodsById) {
    if (item.foodId() != null) {
      return item.foodId();
    }
    StoredShoppingProduct product = productsById.get(item.productId());
    if (product != null && product.product().linkedFoodItemId() != null) {
      return product.product().linkedFoodItemId();
    }
    return foodsById.containsKey(item.productId()) ? item.productId() : null;
  }

  private static CatalogStoreProduct resolveStoreProduct(
      String productId,
      Map<String, StoredShoppingProduct> productsById,
      Map<String, CatalogStoreProduct> storeProductsById) {
    StoredShoppingProduct own = productsById.get(productId);
    if (own != null && own.product().storeProductId() != null) {
      return storeProductsById.get(own.product().storeProductId());
    }
    return storeProductsById.get(productId);
  }

  /**
   * Lo que hay que comprar para la semana del plan.
   *
   * <p>Suma los gramos que cada alimento aparece a lo largo de la semana natural en curso del plan
   * activo, y por cada uno pide los envases que hacen falta para cubrirlos. La semana entera de una
   * vez, que es como se hace la compra.
   *
   * <p><b>Lo que el plan pide y la tienda no tiene catalogado entra igualmente, sin precio.</b> Es
   * el punto: la lista sirve para saber qué comprar, y omitir lo que falta por catalogar la dejaría
   * coherente en euros y muda sobre la mitad de la cena. El artículo apunta al alimento por su id
   * —la referencia es blanda, sin clave foránea— y la pantalla ya sabe enseñar un id que no
   * resuelve.
   *
   * <p>Vacío cuando no hay plan activo, y entonces quien llama se queda con el catálogo entero como
   * hasta ahora.
   */
  private record PlanBuild(
      List<ShoppingListItem> items, List<ShoppingListUncoveredItem> uncovered) {
    private static final PlanBuild EMPTY = new PlanBuild(List.of(), List.of());
  }

  private PlanBuild buildFromPlanDays(
      UUID userId,
      List<ResolvedDay> days,
      LocalDate weekStartDate,
      Map<String, PantryItem> pantryByFood) {
    List<ResolvedDay> orderedDays =
        days.stream().sorted(Comparator.comparingInt(ResolvedDay::dayNumber)).toList();
    Map<String, BigDecimal> gramsByFood = new LinkedHashMap<>();
    Map<String, List<ShoppingListItemUse>> usesByFood = new LinkedHashMap<>();
    List<ShoppingListUncoveredItem> uncovered = new ArrayList<>();
    for (ResolvedDay day : orderedDays) {
      DayOfWeek dayOfWeek = DayOfWeek.of(day.dayNumber());
      for (ResolvedMeal meal : day.meals()) {
        String mealName = resolveMealName(meal);
        if (meal.instructions() != null && !meal.instructions().isBlank()) {
          ShoppingListUncoveredReason reason =
              meal.items().isEmpty()
                  ? ShoppingListUncoveredReason.INSTRUCTIONS_ONLY
                  : ShoppingListUncoveredReason.INSTRUCTIONS_WITH_ITEMS;
          uncovered.add(
              new ShoppingListUncoveredItem(
                  dayOfWeek, meal.mealType(), mealName, reason, meal.instructions().trim()));
        }
        for (ResolvedItem item : meal.items()) {
          if (item.unresolved() != null && !item.unresolved().isBlank()) {
            uncovered.add(
                new ShoppingListUncoveredItem(
                    dayOfWeek,
                    meal.mealType(),
                    mealName,
                    ShoppingListUncoveredReason.UNRESOLVED,
                    unresolvedText(item)));
            continue;
          }
          String dishName =
              item.foodId() == null && item.label() != null && !item.label().isBlank()
                  ? item.label().trim()
                  : null;
          for (ResolvedItem.IngredientNeed need : item.ingredients()) {
            if (need.foodId() != null && need.grams() > 0) {
              BigDecimal grams = BigDecimal.valueOf(need.grams()).setScale(1, RoundingMode.HALF_UP);
              if (grams.signum() <= 0) {
                continue;
              }
              gramsByFood.merge(need.foodId(), grams, BigDecimal::add);
              usesByFood
                  .computeIfAbsent(need.foodId(), key -> new ArrayList<>())
                  .add(
                      new ShoppingListItemUse(
                          dayOfWeek, meal.mealType(), mealName, dishName, grams));
            }
          }
        }
      }
    }
    if (gramsByFood.isEmpty()) {
      return PlanBuild.EMPTY;
    }

    Map<String, BigDecimal> unitWeightByFood = unitWeightsByFood();
    Map<String, List<CatalogStoreProduct>> catalogByFood = new LinkedHashMap<>();
    for (CatalogStoreProduct product : storeProductRepository.findAll(null)) {
      if (product.foodId() != null && product.available()) {
        catalogByFood.computeIfAbsent(product.foodId(), key -> new ArrayList<>()).add(product);
      }
    }
    List<StoredShoppingProduct> ownerProducts = productRepository.findAllByOwner(userId);
    Map<String, StoredShoppingProduct> ownByStoreProduct =
        ownerProducts.stream()
            .filter(stored -> stored.product().storeProductId() != null)
            .collect(
                Collectors.toMap(
                    stored -> stored.product().storeProductId(),
                    stored -> stored,
                    (first, second) -> first));
    Map<String, StoredShoppingProduct> customByFood =
        ownerProducts.stream()
            .filter(
                stored ->
                    stored.product().storeProductId() == null
                        && stored.product().linkedFoodItemId() != null)
            .collect(
                Collectors.toMap(
                    stored -> stored.product().linkedFoodItemId(),
                    stored -> stored,
                    (first, second) -> first));

    List<ShoppingListItem> items = new ArrayList<>();
    gramsByFood.forEach(
        (foodId, grams) -> {
          List<ShoppingListItemUse> uses = usesByFood.getOrDefault(foodId, List.of());
          Integer weeklyServings = uses.isEmpty() ? null : uses.size();
          PantryCalculator.Deduction deduction =
              PantryCalculator.deduct(grams, uses, pantryByFood.get(foodId), weekStartDate);
          BigDecimal deductedGrams = deduction.deductedGrams();

          BigDecimal gramsToCover =
              deduction.isFullyCovered() ? grams : deduction.remainingToBuyGrams();
          CatalogStoreProduct product =
              StoreProductSelector.selectBest(
                      catalogByFood.getOrDefault(foodId, List.of()),
                      sp ->
                          new StoreProductSelector.Candidate(
                              sp.id(),
                              sp.packageAmount(),
                              sp.packageUnit(),
                              effectivePrice(sp, ownByStoreProduct)),
                      gramsToCover,
                      unitWeightByFood.get(foodId))
                  .orElse(null);
          String resolvedProductId;
          BigDecimal unitPrice;
          if (product != null) {
            StoredShoppingProduct own = ownByStoreProduct.get(product.id());
            resolvedProductId = own != null ? own.id() : product.id();
            unitPrice = effectivePrice(product, ownByStoreProduct);
          } else {
            StoredShoppingProduct custom = customByFood.get(foodId);
            if (custom != null) {
              resolvedProductId = custom.id();
              unitPrice = custom.product().estimatedPriceEur();
            } else {
              resolvedProductId = foodId;
              unitPrice = null;
            }
          }

          if (deduction.isFullyCovered()) {
            items.add(
                new ShoppingListItem(
                    resolvedProductId,
                    0,
                    unitPrice == null ? null : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP),
                    false,
                    ShoppingUnit.UD,
                    weeklyServings,
                    uses,
                    true,
                    foodId,
                    deductedGrams));
            return;
          }

          if (product == null) {
            // Sin envase estructurado: entra con 1 provisional marcado como sin calcular.
            items.add(
                new ShoppingListItem(
                    resolvedProductId,
                    1,
                    unitPrice,
                    false,
                    ShoppingUnit.UD,
                    weeklyServings,
                    uses,
                    false,
                    foodId,
                    deductedGrams));
            return;
          }

          OptionalInt calculatedPackages =
              GroceryQuantityCalculator.packagesForCovering(
                  deduction.remainingToBuyGrams().doubleValue(),
                  product.packageAmount(),
                  product.packageUnit(),
                  unitWeightByFood.get(foodId));
          int packages = calculatedPackages.orElse(1);
          boolean quantityCalculated = calculatedPackages.isPresent();
          items.add(
              new ShoppingListItem(
                  resolvedProductId,
                  packages,
                  unitPrice == null ? null : unitPrice.multiply(BigDecimal.valueOf(packages)),
                  false,
                  ShoppingUnit.UD,
                  weeklyServings,
                  uses,
                  quantityCalculated,
                  foodId,
                  deductedGrams));
        });
    return new PlanBuild(items, uncovered);
  }

  private static BigDecimal effectivePrice(
      CatalogStoreProduct product, Map<String, StoredShoppingProduct> ownByStoreProduct) {
    StoredShoppingProduct own = ownByStoreProduct.get(product.id());
    return own != null && own.product().estimatedPriceEur() != null
        ? own.product().estimatedPriceEur()
        : product.priceEur();
  }

  private static String unresolvedText(ResolvedItem item) {
    String ref = item.unresolved().trim();
    return item.foodId() == null
        ? "Receta no encontrada: " + ref
        : "Alimento no encontrado: " + ref;
  }

  private static String resolveMealName(ResolvedMeal meal) {
    if (meal.name() != null && !meal.name().isBlank()) {
      return meal.name().trim();
    }
    return switch (meal.mealType()) {
      case BREAKFAST -> "Desayuno";
      case MID_MORNING -> "Media mañana";
      case LUNCH -> "Comida";
      case SNACK -> "Merienda";
      case PRE_WORKOUT -> "Pre-entreno";
      case POST_WORKOUT -> "Post-entreno";
      case DINNER -> "Cena";
    };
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

  private Map<String, CatalogStoreProduct> storeProductsById() {
    if (storeProductRepository == null) {
      return Map.of();
    }
    return storeProductRepository.findAll(null).stream()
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

  private Map<String, BigDecimal> unitWeightsByFood() {
    if (foodCatalogRepository == null) {
      return Map.of();
    }
    Map<String, BigDecimal> weights = new java.util.HashMap<>();
    for (CatalogFood food : foodCatalogRepository.findAll()) {
      if (food.unitWeightGrams() != null && food.unitWeightGrams().signum() > 0) {
        weights.put(food.id(), food.unitWeightGrams());
      }
    }
    return weights;
  }

  private Map<String, StoredShoppingProduct> productsById(UUID userId) {
    return productRepository.findAllByOwner(userId).stream()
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

  private static Map<String, String> imageUrlsByProductOrFood(
      Collection<CatalogStoreProduct> storeProducts) {
    Map<String, String> urls = new java.util.HashMap<>();
    for (CatalogStoreProduct sp : storeProducts) {
      if (sp.imageUrl() == null || sp.imageUrl().isBlank()) {
        continue;
      }
      urls.put(sp.id(), sp.imageUrl());
      if (sp.foodId() != null) {
        urls.putIfAbsent("food:" + sp.foodId(), sp.imageUrl());
      }
    }
    return urls;
  }

  private Entry toEntry(
      StoredShoppingListItem stored,
      Map<String, StoredShoppingProduct> productsById,
      Map<String, CatalogStoreProduct> storeProductsById,
      Map<String, String> imageUrls,
      Instant now) {
    String productId = stored.item().productId();
    StoredShoppingProduct product = productsById.get(productId);
    CatalogStoreProduct storeProduct =
        resolveStoreProduct(productId, productsById, storeProductsById);
    String productName =
        product != null
            ? product.product().name()
            : foodLookup.findById(productId).map(FoodItem::name).orElse(productId);
    ShoppingCategory category =
        product == null ? ShoppingCategory.OTROS : product.product().category();
    // Servings only surface for items whose product is genuinely linked to a nutrition food
    // (FOR-108) — never fabricated for non-food/unresolved items.
    boolean linkedToFood = product != null && product.product().linkedFoodItemId() != null;
    Integer servings = linkedToFood ? stored.item().servings() : null;
    // Link-out URL (FOR-109): resolved the same way as name/category — null when the product no
    // longer resolves or genuinely has no stored URL, never a broken link.
    String productUrl = product == null ? null : product.product().url();
    // Line cost is derived LIVE from the product's current price (mirrors updateQuantity() and
    // ShoppingBudgetCalculator, which already do this), so an edited product price is reflected
    // immediately instead of showing a stale stored snapshot. Falls back to the stored snapshot
    // when the product no longer resolves, same as name/category/url above (no crash, no
    // fabricated cost).
    BigDecimal estimatedCostEur =
        product == null
            ? stored.item().estimatedCostEur()
            : product.product().estimatedPriceEur() == null
                ? null
                : product
                    .product()
                    .estimatedPriceEur()
                    .multiply(BigDecimal.valueOf(stored.item().quantity()))
                    .setScale(2, RoundingMode.HALF_UP);
    String packageSize = product == null ? null : product.product().packageSize();
    BigDecimal unitPriceEur = product == null ? null : product.product().estimatedPriceEur();
    String imageUrl = imageUrls.get(productId);
    if (imageUrl == null && product != null && product.product().linkedFoodItemId() != null) {
      imageUrl = imageUrls.get("food:" + product.product().linkedFoodItemId());
    }
    String resolvedFoodId =
        stored.item().foodId() != null
            ? stored.item().foodId()
            : (product == null ? null : product.product().linkedFoodItemId());
    boolean hasPrice = unitPriceEur != null || estimatedCostEur != null;
    boolean refreshableFromStore =
        storeProduct != null
            && storeProduct.externalId() != null
            && !storeProduct.externalId().isBlank();
    StorePriceFreshness freshness =
        StorePriceFreshness.evaluate(
            hasPrice,
            storeProduct == null ? null : storeProduct.lastSyncedAt(),
            product == null ? null : product.product().lastCheckedAt(),
            refreshableFromStore,
            now,
            priceStaleAfterDays);
    boolean productAvailable = storeProduct == null || storeProduct.available();
    return new Entry(
        stored.id(),
        productId,
        productName,
        category,
        stored.item().quantity(),
        product != null,
        estimatedCostEur,
        stored.item().checked(),
        stored.item().unit(),
        servings,
        productUrl,
        packageSize,
        unitPriceEur,
        imageUrl,
        stored.item().requiredGrams(),
        stored.item().uses(),
        stored.item().quantityCalculated(),
        resolvedFoodId,
        stored.item().pantryDeductedGrams(),
        stored.item().isCoveredByPantry(),
        freshness.syncedAt(),
        freshness.ageDays(),
        freshness.stale(),
        productAvailable);
  }
}
