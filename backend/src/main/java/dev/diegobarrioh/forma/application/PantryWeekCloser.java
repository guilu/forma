package dev.diegobarrioh.forma.application;

import dev.diegobarrioh.forma.domain.DiaryFoodConsumption;
import dev.diegobarrioh.forma.domain.FoodShelfLife;
import dev.diegobarrioh.forma.domain.GroceryQuantityCalculator;
import dev.diegobarrioh.forma.domain.PantryCalculator;
import dev.diegobarrioh.forma.domain.PantryItem;
import dev.diegobarrioh.forma.domain.PantryItemSource;
import dev.diegobarrioh.forma.domain.ShoppingListItem;
import dev.diegobarrioh.forma.domain.ShoppingListSource;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Cierra la semana anterior de una lista de plan y actualiza la despensa con los sobrantes (issues
 * #307, #321, #323 y #325).
 *
 * <p>Orquesta la persistencia sobre {@link PantryRepository} y consulta el consumo real del diario
 * a través del puerto {@link DiaryFoodConsumptionSource}, delegando las reglas puras de arrastre,
 * diario/plan y caducidad en {@link PantryCalculator}. Solo actúa cuando la lista anterior proviene
 * de un plan y pertenece a una semana estrictamente anterior a {@code nextWeekStartDate},
 * manteniendo la idempotencia al regenerar dentro de la misma semana. Para existencias {@link
 * PantryItemSource#MANUAL}, interpreta {@code pantry_item.updated_at} en la zona horaria del {@link
 * Clock} de la aplicación como la fecha en que el usuario contó lo que había.
 */
@Component
public class PantryWeekCloser {

  /** Datos del catálogo necesarios para convertir envases y consultar caducidades al cerrar. */
  public record Catalog(
      Map<String, CatalogFood> foodsById,
      Map<String, StoredShoppingProduct> productsById,
      Map<String, CatalogStoreProduct> storeProductsById) {

    public static final Catalog EMPTY = new Catalog(Map.of(), Map.of(), Map.of());

    public Catalog {
      foodsById = foodsById == null ? Map.of() : Map.copyOf(foodsById);
      productsById = productsById == null ? Map.of() : Map.copyOf(productsById);
      storeProductsById = storeProductsById == null ? Map.of() : Map.copyOf(storeProductsById);
    }
  }

  private final PantryRepository pantryRepository;
  private final Clock clock;
  private final DiaryFoodConsumptionSource diaryConsumptionSource;

  @Autowired
  public PantryWeekCloser(
      PantryRepository pantryRepository,
      Clock clock,
      DiaryFoodConsumptionSource diaryConsumptionSource) {
    this.pantryRepository =
        Objects.requireNonNull(pantryRepository, "pantryRepository must not be null");
    this.clock = Objects.requireNonNull(clock, "clock must not be null");
    this.diaryConsumptionSource =
        Objects.requireNonNull(diaryConsumptionSource, "diaryConsumptionSource must not be null");
  }

  public PantryWeekCloser(PantryRepository pantryRepository, Clock clock) {
    this(pantryRepository, clock, DiaryFoodConsumptionSource.EMPTY);
  }

  public PantryWeekCloser(PantryRepository pantryRepository) {
    this(pantryRepository, Clock.systemDefaultZone(), DiaryFoodConsumptionSource.EMPTY);
  }

  /**
   * Cierra {@code previous} si es una lista de {@link ShoppingListSource#PLAN} de una semana
   * estrictamente anterior a {@code nextWeekStartDate}; en caso contrario no modifica la despensa.
   */
  public void closeIfNeeded(
      UUID userId,
      ActiveShoppingList previous,
      LocalDate nextWeekStartDate,
      Instant now,
      Catalog catalog) {
    if (previous == null
        || previous.source() != ShoppingListSource.PLAN
        || !previous.weekStartDate().isBefore(nextWeekStartDate)) {
      return;
    }
    Catalog resolvedCatalog = catalog == null ? Catalog.EMPTY : catalog;
    DiaryFoodConsumption diary =
        diaryConsumptionSource.consumptionBetween(
            userId, previous.weekStartDate(), nextWeekStartDate);
    Map<String, StoredPantryItem> existingPantry = pantryByFood(userId);
    Set<String> processedFoods = new HashSet<>();

    for (StoredShoppingListItem stored : previous.items()) {
      String processed =
          closeItem(
              userId,
              stored.item(),
              previous.weekStartDate(),
              nextWeekStartDate,
              now,
              existingPantry,
              resolvedCatalog,
              diary);
      if (processed != null) {
        processedFoods.add(processed);
      }
    }

    closeUnlistedPantryConsumedInDiary(
        userId,
        previous.weekStartDate(),
        nextWeekStartDate,
        now,
        existingPantry,
        processedFoods,
        resolvedCatalog,
        diary);

    deleteExpiredUnprocessed(userId, existingPantry, processedFoods, nextWeekStartDate);
  }

  private String closeItem(
      UUID userId,
      ShoppingListItem item,
      LocalDate closedWeekStartDate,
      LocalDate nextWeekStartDate,
      Instant now,
      Map<String, StoredPantryItem> existingPantry,
      Catalog catalog,
      DiaryFoodConsumption diary) {
    if (item.isManual()) {
      return null;
    }
    BigDecimal requiredGrams = item.requiredGrams();
    if (requiredGrams == null || requiredGrams.signum() <= 0) {
      return null;
    }
    String foodId = resolveFoodId(item, catalog.productsById(), catalog.foodsById());
    if (foodId == null) {
      return null;
    }

    CatalogFood food = catalog.foodsById().get(foodId);
    BigDecimal unitWeight =
        food != null && food.unitWeightGrams() != null && food.unitWeightGrams().signum() > 0
            ? food.unitWeightGrams()
            : null;
    CatalogStoreProduct sp =
        resolveStoreProduct(item.productId(), catalog.productsById(), catalog.storeProductsById());
    Optional<BigDecimal> packageGrams =
        sp == null
            ? Optional.empty()
            : GroceryQuantityCalculator.packageGrams(
                sp.packageAmount(), sp.packageUnit(), unitWeight);
    FoodShelfLife shelfLife = food == null ? FoodShelfLife.unknown() : food.shelfLife();
    StoredPantryItem existingStored = existingPantry.get(foodId);
    PantryItem existing = existingStored == null ? null : existingStored.item();
    LocalDate manualCountedOn = manualCountedOn(existingStored);
    if (manualCountedOn != null && !manualCountedOn.isBefore(nextWeekStartDate)) {
      // Corrección manual hecha ya en la semana nueva (o después): no pertenece a la semana que
      // se cierra y se conserva intacta, incluida su fecha de recuento.
      return foodId;
    }

    Optional<PantryItem> next =
        PantryCalculator.carryoverOnWeekClose(
            new PantryCalculator.WeekItemClosure(
                foodId,
                requiredGrams,
                item.uses(),
                item.quantity(),
                item.checked(),
                item.quantityCalculated(),
                packageGrams,
                existing,
                manualCountedOn,
                shelfLife,
                closedWeekStartDate,
                nextWeekStartDate,
                diary));

    applyOutcome(userId, foodId, existing, next, now);
    return foodId;
  }

  /**
   * Descuenta el consumo fuera del plan registrado en el diario sobre alimentos que estaban en la
   * despensa aunque no figuraran en la lista cerrada de la semana anterior (issue #325).
   */
  private void closeUnlistedPantryConsumedInDiary(
      UUID userId,
      LocalDate closedWeekStartDate,
      LocalDate nextWeekStartDate,
      Instant now,
      Map<String, StoredPantryItem> existingPantry,
      Set<String> processedFoods,
      Catalog catalog,
      DiaryFoodConsumption diary) {
    if (diary.isEmpty()) {
      return;
    }
    for (Map.Entry<String, StoredPantryItem> entry : existingPantry.entrySet()) {
      String foodId = entry.getKey();
      if (processedFoods.contains(foodId)) {
        continue;
      }
      StoredPantryItem stored = entry.getValue();
      LocalDate manualCountedOn = manualCountedOn(stored);
      if (manualCountedOn != null && !manualCountedOn.isBefore(nextWeekStartDate)) {
        continue;
      }
      LocalDate effectiveStart =
          manualCountedOn != null && !manualCountedOn.isBefore(closedWeekStartDate)
              ? manualCountedOn
              : closedWeekStartDate;
      if (!diary.hasConsumptionForFoodBetween(foodId, effectiveStart, nextWeekStartDate)) {
        continue;
      }

      CatalogFood food = catalog.foodsById().get(foodId);
      FoodShelfLife shelfLife = food == null ? FoodShelfLife.unknown() : food.shelfLife();
      Optional<PantryItem> next =
          PantryCalculator.carryoverOnWeekClose(
              new PantryCalculator.WeekItemClosure(
                  foodId,
                  BigDecimal.ZERO,
                  List.of(),
                  0,
                  false,
                  false,
                  Optional.empty(),
                  stored.item(),
                  manualCountedOn,
                  shelfLife,
                  closedWeekStartDate,
                  nextWeekStartDate,
                  diary));

      applyOutcome(userId, foodId, stored.item(), next, now);
      processedFoods.add(foodId);
    }
  }

  private LocalDate manualCountedOn(StoredPantryItem stored) {
    if (stored == null || stored.item().source() != PantryItemSource.MANUAL) {
      return null;
    }
    return LocalDate.ofInstant(stored.updatedAt(), clock.getZone());
  }

  private void applyOutcome(
      UUID userId, String foodId, PantryItem existing, Optional<PantryItem> next, Instant now) {
    if (next.isPresent()) {
      pantryRepository.upsert(userId, next.get(), now);
    } else if (existing != null) {
      pantryRepository.deleteByOwnerAndFood(userId, foodId);
    }
  }

  /**
   * Limpia sobrantes automáticos caducados de alimentos que no aparecieron en la semana cerrada.
   */
  private void deleteExpiredUnprocessed(
      UUID userId,
      Map<String, StoredPantryItem> existingPantry,
      Set<String> processedFoods,
      LocalDate nextWeekStartDate) {
    for (Map.Entry<String, StoredPantryItem> entry : existingPantry.entrySet()) {
      PantryItem item = entry.getValue().item();
      if (!processedFoods.contains(entry.getKey())
          && item.source() == PantryItemSource.AUTO
          && item.isExpiredOn(nextWeekStartDate)) {
        pantryRepository.deleteByOwnerAndFood(userId, entry.getKey());
      }
    }
  }

  private Map<String, StoredPantryItem> pantryByFood(UUID userId) {
    Map<String, StoredPantryItem> byFood = new HashMap<>();
    for (StoredPantryItem stored : pantryRepository.findAllByOwner(userId)) {
      byFood.put(stored.item().foodId(), stored);
    }
    return byFood;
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

  static CatalogStoreProduct resolveStoreProduct(
      String productId,
      Map<String, StoredShoppingProduct> productsById,
      Map<String, CatalogStoreProduct> storeProductsById) {
    StoredShoppingProduct own = productsById.get(productId);
    if (own != null && own.product().storeProductId() != null) {
      return storeProductsById.get(own.product().storeProductId());
    }
    return storeProductsById.get(productId);
  }
}
