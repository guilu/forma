package dev.diegobarrioh.forma.application;

import dev.diegobarrioh.forma.application.ShoppingListView.Entry;
import dev.diegobarrioh.forma.domain.FoodItem;
import dev.diegobarrioh.forma.domain.FoodLookup;
import dev.diegobarrioh.forma.domain.GroceryQuantityCalculator;
import dev.diegobarrioh.forma.domain.ShoppingCategory;
import dev.diegobarrioh.forma.domain.ShoppingList;
import dev.diegobarrioh.forma.domain.ShoppingListItem;
import dev.diegobarrioh.forma.domain.ShoppingListItemUse;
import dev.diegobarrioh.forma.domain.ShoppingListSource;
import dev.diegobarrioh.forma.domain.ShoppingListStatus;
import dev.diegobarrioh.forma.domain.ShoppingListUncoveredItem;
import dev.diegobarrioh.forma.domain.ShoppingListUncoveredReason;
import dev.diegobarrioh.forma.domain.ShoppingUnit;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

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
        null);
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
      FoodCatalogRepository foodCatalogRepository) {
    this.listRepository = listRepository;
    this.productRepository = productRepository;
    this.budgetService = budgetService;
    this.currentUserProvider = currentUserProvider;
    this.storeProductRepository = storeProductRepository;
    this.plannedWeek = plannedWeek;
    this.foodLookup = foodLookup;
    this.clock = clock;
    this.foodCatalogRepository = foodCatalogRepository;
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
    Map<String, String> imageUrls = imageUrlsByProductOrFood();

    var entries =
        active.items().stream().map(stored -> toEntry(stored, productsById, imageUrls)).toList();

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
   */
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
    List<String> catalogIds =
        storeProductRepository.findAll(null).stream().map(CatalogStoreProduct::id).toList();
    productRepository.addMissingCatalogReferences(userId, catalogIds);

    Instant generatedAt = Instant.now(clock).truncatedTo(ChronoUnit.MICROS);
    LocalDate today = LocalDate.ofInstant(generatedAt, clock.getZone());
    LocalDate weekStartDate = today.with(DayOfWeek.MONDAY);

    Optional<PlannedWeekSource.ActivePlanWeek> activePlanWeek =
        plannedWeek.activePlanWeek(userId, today);
    PlanBuild fromPlan =
        activePlanWeek.map(week -> buildFromPlanDays(userId, week.days())).orElse(PlanBuild.EMPTY);
    boolean usedPlan = !fromPlan.items().isEmpty();
    ShoppingListSource source = usedPlan ? ShoppingListSource.PLAN : ShoppingListSource.CATALOG;
    UUID sourcePlanId = usedPlan ? activePlanWeek.orElseThrow().plan().id() : null;
    List<ShoppingListUncoveredItem> uncovered = usedPlan ? fromPlan.uncovered() : List.of();
    var freshItems =
        usedPlan
            ? fromPlan.items()
            : productRepository.findAllByOwner(userId).stream()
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
    listRepository
        .regenerate(userId, freshItems, weekStartDate, generatedAt, source, sourcePlanId, uncovered)
        .orElseThrow(() -> new NotFoundException("No hay lista de compra activa"));
    return currentView();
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

  private PlanBuild buildFromPlanDays(UUID userId, List<ResolvedDay> days) {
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
    Comparator<CatalogStoreProduct> preferredCatalogProduct =
        Comparator.comparing(
                (CatalogStoreProduct product) ->
                    !GroceryQuantityCalculator.isCoverablePackage(
                        product.packageAmount(),
                        product.packageUnit(),
                        unitWeightByFood.get(product.foodId())))
            .thenComparing(
                CatalogStoreProduct::id, Comparator.nullsLast(Comparator.naturalOrder()));

    Map<String, CatalogStoreProduct> catalogByFood = new LinkedHashMap<>();
    for (CatalogStoreProduct product : storeProductRepository.findAll(null)) {
      if (product.foodId() != null && product.available()) {
        // Entre varios productos disponibles para el mismo alimento, preferimos el que permite
        // calcular envases (masa, volumen o UD con peso por unidad del alimento) y desempatamos de
        // forma estable por id para no depender del orden de la consulta.
        catalogByFood.merge(
            product.foodId(),
            product,
            (current, candidate) ->
                preferredCatalogProduct.compare(candidate, current) < 0 ? candidate : current);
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
          CatalogStoreProduct product = catalogByFood.get(foodId);
          if (product == null) {
            StoredShoppingProduct custom = customByFood.get(foodId);
            if (custom != null) {
              BigDecimal customPrice = custom.product().estimatedPriceEur();
              items.add(
                  new ShoppingListItem(
                      custom.id(),
                      1,
                      customPrice,
                      false,
                      ShoppingUnit.UD,
                      weeklyServings,
                      uses,
                      false));
              return;
            }
            // Sin precio ni envase estructurado: entra con 1 provisional marcado como sin calcular.
            items.add(
                new ShoppingListItem(
                    foodId, 1, null, false, ShoppingUnit.UD, weeklyServings, uses, false));
            return;
          }
          OptionalInt calculatedPackages =
              GroceryQuantityCalculator.packagesForCovering(
                  grams.doubleValue(),
                  product.packageAmount(),
                  product.packageUnit(),
                  unitWeightByFood.get(foodId));
          int packages = calculatedPackages.orElse(1);
          boolean quantityCalculated = calculatedPackages.isPresent();
          StoredShoppingProduct own = ownByStoreProduct.get(product.id());
          BigDecimal price =
              own != null && own.product().estimatedPriceEur() != null
                  ? own.product().estimatedPriceEur()
                  : product.priceEur();
          items.add(
              new ShoppingListItem(
                  own != null ? own.id() : product.id(),
                  packages,
                  price == null ? null : price.multiply(BigDecimal.valueOf(packages)),
                  false,
                  ShoppingUnit.UD,
                  weeklyServings,
                  uses,
                  quantityCalculated));
        });
    return new PlanBuild(items, uncovered);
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

  private Map<String, String> imageUrlsByProductOrFood() {
    if (storeProductRepository == null) {
      return Map.of();
    }
    Map<String, String> urls = new java.util.HashMap<>();
    for (CatalogStoreProduct sp : storeProductRepository.findAll(null)) {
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
      Map<String, String> imageUrls) {
    String productId = stored.item().productId();
    StoredShoppingProduct product = productsById.get(productId);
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
        stored.item().quantityCalculated());
  }
}
