package dev.diegobarrioh.forma.application;

import dev.diegobarrioh.forma.domain.FoodShelfLife;
import dev.diegobarrioh.forma.domain.GroceryQuantityCalculator;
import dev.diegobarrioh.forma.domain.PantryCalculator;
import dev.diegobarrioh.forma.domain.PantryItem;
import dev.diegobarrioh.forma.domain.ShoppingListItem;
import dev.diegobarrioh.forma.domain.ShoppingListItemUse;
import dev.diegobarrioh.forma.domain.ShoppingListUncoveredItem;
import dev.diegobarrioh.forma.domain.ShoppingListUncoveredReason;
import dev.diegobarrioh.forma.domain.ShoppingUnit;
import dev.diegobarrioh.forma.domain.StoreProductSelector;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.stream.Collectors;

/**
 * Construye los artículos, usos y avisos no cubiertos de la lista de la compra a partir de los días
 * resueltos del plan semanal (issue #321).
 *
 * <p>Pura y sin dependencias de Spring ni de repositorios (ADR-001): recibe los días resueltos, el
 * catálogo (tienda, productos propios del usuario y alimentos), la despensa disponible y el lunes
 * de la semana, y devuelve el resultado listo para persistir o comparar.
 *
 * <p><b>Lo que el plan pide y la tienda no tiene catalogado entra igualmente, sin precio.</b> El
 * artículo apunta al alimento por su id —referencia blanda— para que la lista no silencie
 * ingredientes del plan. Si el plan no arroja ningún ingrediente con gramos positivos, devuelve
 * {@link Result#EMPTY} para que el servicio caiga al catálogo completo.
 */
public final class ShoppingListPlanBuilder {

  /** Catálogo de referencia y productos propios necesarios para resolver cada alimento del plan. */
  public record Catalog(
      List<CatalogStoreProduct> storeProducts,
      List<StoredShoppingProduct> ownerProducts,
      Map<String, CatalogFood> foodsById) {

    public static final Catalog EMPTY = new Catalog(List.of(), List.of(), Map.of());

    public Catalog {
      storeProducts = storeProducts == null ? List.of() : List.copyOf(storeProducts);
      ownerProducts = ownerProducts == null ? List.of() : List.copyOf(ownerProducts);
      foodsById = foodsById == null ? Map.of() : Map.copyOf(foodsById);
    }
  }

  /**
   * Artículos generados desde el plan (con sus usos y descuentos), comidas no cubiertas y huella
   * determinista (SHA-256) de los datos de plan y catálogo usados al construirla (issue #322).
   */
  public record Result(
      List<ShoppingListItem> items,
      List<ShoppingListUncoveredItem> uncovered,
      String catalogFingerprint) {

    public static final Result EMPTY = new Result(List.of(), List.of(), null);

    public Result(List<ShoppingListItem> items, List<ShoppingListUncoveredItem> uncovered) {
      this(items, uncovered, null);
    }

    public Result {
      items = items == null ? List.of() : List.copyOf(items);
      uncovered = uncovered == null ? List.of() : List.copyOf(uncovered);
      if (catalogFingerprint != null && catalogFingerprint.isBlank()) {
        catalogFingerprint = null;
      }
    }

    public boolean isEmpty() {
      return items.isEmpty();
    }
  }

  private record PlanDemand(
      Map<String, BigDecimal> gramsByFood,
      Map<String, List<ShoppingListItemUse>> usesByFood,
      List<ShoppingListUncoveredItem> uncovered) {}

  private record IndexedCatalog(
      Map<String, List<CatalogStoreProduct>> availableStoreByFood,
      Map<String, StoredShoppingProduct> ownByStoreProduct,
      Map<String, StoredShoppingProduct> customByFood,
      Map<String, CatalogFood> foodsById) {}

  private record ProductChoice(
      CatalogStoreProduct storeProduct, String resolvedProductId, BigDecimal unitPrice) {}

  private record FingerprintEntry(
      String foodId,
      BigDecimal requiredGrams,
      BigDecimal unitWeightGrams,
      CatalogFood food,
      ProductChoice choice) {}

  private record BuiltItem(ShoppingListItem item, FingerprintEntry fingerprint) {}

  /**
   * Calcula la lista de compra semanal para {@code days} en la semana que empieza en {@code
   * weekStartDate}, descontando las existencias no caducadas de {@code pantryByFood}.
   */
  public Result build(
      List<ResolvedDay> days,
      Catalog catalog,
      Map<String, PantryItem> pantryByFood,
      LocalDate weekStartDate) {
    Objects.requireNonNull(weekStartDate, "weekStartDate must not be null");
    if (days == null || days.isEmpty()) {
      return Result.EMPTY;
    }

    PlanDemand demand = collectPlanDemand(days);
    if (demand.gramsByFood().isEmpty()) {
      return Result.EMPTY;
    }

    IndexedCatalog indexed = indexCatalog(catalog == null ? Catalog.EMPTY : catalog);
    Map<String, PantryItem> pantry = pantryByFood == null ? Map.of() : pantryByFood;

    List<ShoppingListItem> items = new ArrayList<>(demand.gramsByFood().size());
    List<FingerprintEntry> fingerprintEntries = new ArrayList<>(demand.gramsByFood().size());
    demand
        .gramsByFood()
        .forEach(
            (foodId, grams) -> {
              BuiltItem built =
                  buildItemForFood(
                      foodId,
                      grams,
                      demand.usesByFood().getOrDefault(foodId, List.of()),
                      indexed,
                      pantry.get(foodId),
                      weekStartDate);
              items.add(built.item());
              fingerprintEntries.add(built.fingerprint());
            });
    return new Result(items, demand.uncovered(), hashFingerprint(fingerprintEntries));
  }

  /**
   * Calcula la huella determinista de plan y catálogo para {@code days} usando exactamente las
   * mismas reglas que {@link #build(List, Catalog, Map, LocalDate)}, o vacío cuando la semana no
   * aporta ingredientes con gramos positivos (issue #322).
   */
  public Optional<String> fingerprint(
      List<ResolvedDay> days,
      Catalog catalog,
      Map<String, PantryItem> pantryByFood,
      LocalDate weekStartDate) {
    return Optional.ofNullable(
        build(days, catalog, pantryByFood, weekStartDate).catalogFingerprint());
  }

  private static PlanDemand collectPlanDemand(List<ResolvedDay> days) {
    List<ResolvedDay> orderedDays =
        days.stream().sorted(Comparator.comparingInt(ResolvedDay::dayNumber)).toList();
    Map<String, BigDecimal> gramsByFood = new LinkedHashMap<>();
    Map<String, List<ShoppingListItemUse>> usesByFood = new LinkedHashMap<>();
    List<ShoppingListUncoveredItem> uncovered = new ArrayList<>();

    for (ResolvedDay day : orderedDays) {
      DayOfWeek dayOfWeek = DayOfWeek.of(day.dayNumber());
      for (ResolvedMeal meal : day.meals()) {
        collectMealDemand(dayOfWeek, meal, gramsByFood, usesByFood, uncovered);
      }
    }
    return new PlanDemand(gramsByFood, usesByFood, uncovered);
  }

  private static void collectMealDemand(
      DayOfWeek dayOfWeek,
      ResolvedMeal meal,
      Map<String, BigDecimal> gramsByFood,
      Map<String, List<ShoppingListItemUse>> usesByFood,
      List<ShoppingListUncoveredItem> uncovered) {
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
              .add(new ShoppingListItemUse(dayOfWeek, meal.mealType(), mealName, dishName, grams));
        }
      }
    }
  }

  private static IndexedCatalog indexCatalog(Catalog catalog) {
    Map<String, List<CatalogStoreProduct>> availableByFood = new LinkedHashMap<>();
    for (CatalogStoreProduct product : catalog.storeProducts()) {
      if (product.foodId() != null && product.available()) {
        availableByFood.computeIfAbsent(product.foodId(), key -> new ArrayList<>()).add(product);
      }
    }
    Map<String, StoredShoppingProduct> ownByStoreProduct =
        catalog.ownerProducts().stream()
            .filter(stored -> stored.product().storeProductId() != null)
            .collect(
                Collectors.toMap(
                    stored -> stored.product().storeProductId(),
                    stored -> stored,
                    (first, second) -> first));
    Map<String, StoredShoppingProduct> customByFood =
        catalog.ownerProducts().stream()
            .filter(
                stored ->
                    stored.product().storeProductId() == null
                        && stored.product().linkedFoodItemId() != null)
            .collect(
                Collectors.toMap(
                    stored -> stored.product().linkedFoodItemId(),
                    stored -> stored,
                    (first, second) -> first));
    return new IndexedCatalog(
        availableByFood, ownByStoreProduct, customByFood, catalog.foodsById());
  }

  private static BuiltItem buildItemForFood(
      String foodId,
      BigDecimal grams,
      List<ShoppingListItemUse> uses,
      IndexedCatalog catalog,
      PantryItem pantryItem,
      LocalDate weekStartDate) {
    Integer weeklyServings = uses.isEmpty() ? null : uses.size();
    PantryCalculator.Deduction deduction =
        PantryCalculator.deduct(grams, uses, pantryItem, weekStartDate);
    BigDecimal deductedGrams = deduction.deductedGrams();
    BigDecimal gramsToCover = deduction.isFullyCovered() ? grams : deduction.remainingToBuyGrams();
    CatalogFood food = catalog.foodsById().get(foodId);
    BigDecimal unitWeight = unitWeightOf(food);

    ProductChoice choice = resolveProduct(foodId, gramsToCover, unitWeight, catalog);
    FingerprintEntry fingerprint = new FingerprintEntry(foodId, grams, unitWeight, food, choice);

    if (deduction.isFullyCovered()) {
      return new BuiltItem(
          new ShoppingListItem(
              choice.resolvedProductId(),
              0,
              choice.unitPrice() == null ? null : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP),
              false,
              ShoppingUnit.UD,
              weeklyServings,
              uses,
              true,
              foodId,
              deductedGrams),
          fingerprint);
    }

    if (choice.storeProduct() == null) {
      // Sin envase estructurado: entra con 1 provisional marcado como sin calcular.
      return new BuiltItem(
          new ShoppingListItem(
              choice.resolvedProductId(),
              1,
              choice.unitPrice(),
              false,
              ShoppingUnit.UD,
              weeklyServings,
              uses,
              false,
              foodId,
              deductedGrams),
          fingerprint);
    }

    OptionalInt calculatedPackages =
        GroceryQuantityCalculator.packagesForCovering(
            deduction.remainingToBuyGrams().doubleValue(),
            choice.storeProduct().packageAmount(),
            choice.storeProduct().packageUnit(),
            unitWeight);
    int packages = calculatedPackages.orElse(1);
    boolean quantityCalculated = calculatedPackages.isPresent();
    BigDecimal totalCost =
        choice.unitPrice() == null
            ? null
            : choice.unitPrice().multiply(BigDecimal.valueOf(packages));
    return new BuiltItem(
        new ShoppingListItem(
            choice.resolvedProductId(),
            packages,
            totalCost,
            false,
            ShoppingUnit.UD,
            weeklyServings,
            uses,
            quantityCalculated,
            foodId,
            deductedGrams),
        fingerprint);
  }

  private static ProductChoice resolveProduct(
      String foodId, BigDecimal gramsToCover, BigDecimal unitWeight, IndexedCatalog catalog) {
    CatalogStoreProduct product =
        StoreProductSelector.selectBest(
                catalog.availableStoreByFood().getOrDefault(foodId, List.of()),
                sp ->
                    new StoreProductSelector.Candidate(
                        sp.id(),
                        sp.packageAmount(),
                        sp.packageUnit(),
                        effectivePrice(sp, catalog.ownByStoreProduct()),
                        sp.hasStoreOrigin()),
                gramsToCover,
                unitWeight)
            .orElse(null);

    if (product != null) {
      StoredShoppingProduct own = catalog.ownByStoreProduct().get(product.id());
      String resolvedProductId = own != null ? own.id() : product.id();
      return new ProductChoice(
          product, resolvedProductId, effectivePrice(product, catalog.ownByStoreProduct()));
    }

    StoredShoppingProduct custom = catalog.customByFood().get(foodId);
    if (custom != null) {
      return new ProductChoice(null, custom.id(), custom.product().estimatedPriceEur());
    }
    return new ProductChoice(null, foodId, null);
  }

  private static BigDecimal unitWeightOf(CatalogFood food) {
    if (food == null || food.unitWeightGrams() == null || food.unitWeightGrams().signum() <= 0) {
      return null;
    }
    return food.unitWeightGrams();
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

  private static String hashFingerprint(List<FingerprintEntry> entries) {
    List<FingerprintEntry> sorted =
        entries.stream().sorted(Comparator.comparing(FingerprintEntry::foodId)).toList();
    StringBuilder payload = new StringBuilder("v1\n");
    for (FingerprintEntry entry : sorted) {
      CatalogStoreProduct sp = entry.choice().storeProduct();
      payload
          .append(entry.foodId())
          .append('\t')
          .append(entry.requiredGrams().setScale(1, RoundingMode.HALF_UP).toPlainString())
          .append('\t')
          .append(formatDecimal(entry.unitWeightGrams()))
          .append('\t')
          .append(formatShelfLife(entry.food()))
          .append('\t')
          .append(entry.choice().resolvedProductId())
          .append('\t')
          .append(sp == null ? "" : sp.id())
          .append('\t')
          .append(sp == null ? "" : formatDecimal(sp.packageAmount()))
          .append('\t')
          .append(sp == null ? "" : normalizeUnit(sp.packageUnit()))
          .append('\n');
    }
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      return HexFormat.of()
          .formatHex(digest.digest(payload.toString().getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException ex) {
      throw new IllegalStateException("SHA-256 algorithm not available", ex);
    }
  }

  private static String formatDecimal(BigDecimal value) {
    if (value == null) {
      return "";
    }
    return value.signum() == 0 ? "0" : value.stripTrailingZeros().toPlainString();
  }

  private static String formatShelfLife(CatalogFood food) {
    if (food == null) {
      return "";
    }
    FoodShelfLife shelfLife = food.shelfLife();
    if (shelfLife.nonPerishable()) {
      return "NON_PERISHABLE";
    }
    return shelfLife.days() == null ? "" : "DAYS:" + shelfLife.days();
  }

  private static String normalizeUnit(String unit) {
    return unit == null ? "" : unit.trim().toUpperCase(Locale.ROOT);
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
}
