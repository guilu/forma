package dev.diegobarrioh.forma.application;

import static org.assertj.core.api.Assertions.assertThat;

import dev.diegobarrioh.forma.application.PantryWeekCloser.Catalog;
import dev.diegobarrioh.forma.domain.MealType;
import dev.diegobarrioh.forma.domain.PantryItem;
import dev.diegobarrioh.forma.domain.PantryItemSource;
import dev.diegobarrioh.forma.domain.ShoppingCategory;
import dev.diegobarrioh.forma.domain.ShoppingListItem;
import dev.diegobarrioh.forma.domain.ShoppingListItemUse;
import dev.diegobarrioh.forma.domain.ShoppingListSource;
import dev.diegobarrioh.forma.domain.ShoppingListStatus;
import dev.diegobarrioh.forma.domain.ShoppingProduct;
import dev.diegobarrioh.forma.domain.ShoppingUnit;
import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Pruebas unitarias puras (sin Spring) de {@link PantryWeekCloser} (issue #321). */
class PantryWeekCloserTest {

  private static final UUID USER_ID = UUID.randomUUID();
  private static final UUID PLAN_ID = UUID.randomUUID();
  private static final LocalDate WEEK_1 = LocalDate.of(2026, 7, 6);
  private static final LocalDate WEEK_2 = LocalDate.of(2026, 7, 13);
  private static final Instant NOW = Instant.parse("2026-07-13T08:00:00Z");

  private final InMemoryPantryRepository pantry = new InMemoryPantryRepository();
  private final PantryWeekCloser closer = new PantryWeekCloser(pantry);

  @Test
  void doesNothingForNullCatalogOrSameWeekList() {
    ActiveShoppingList catalogList =
        new ActiveShoppingList(
            "l1",
            WEEK_1,
            ShoppingListStatus.ACTIVE,
            null,
            List.of(),
            NOW,
            ShoppingListSource.CATALOG,
            null);
    ActiveShoppingList sameWeekPlan =
        planList(WEEK_2, List.of(checkedItem("whey", "sp-whey", 1, "190.0", true)));

    closer.closeIfNeeded(USER_ID, null, WEEK_2, NOW, Catalog.EMPTY);
    closer.closeIfNeeded(USER_ID, catalogList, WEEK_2, NOW, Catalog.EMPTY);
    closer.closeIfNeeded(USER_ID, sameWeekPlan, WEEK_2, NOW, Catalog.EMPTY);

    assertThat(pantry.findAllByOwner(USER_ID)).isEmpty();
  }

  @Test
  void carriesOverCheckedCalculableItemsRespectsShelfLifeAndUnitWeightsAndRemovesExhausted() {
    pantry.upsert(
        USER_ID,
        new PantryItem(
            "oats", new BigDecimal("200.0"), WEEK_1.minusWeeks(1), null, PantryItemSource.AUTO),
        NOW);
    pantry.upsert(
        USER_ID,
        new PantryItem(
            "expired-auto",
            new BigDecimal("100.0"),
            WEEK_1.minusWeeks(1),
            LocalDate.of(2026, 7, 10),
            PantryItemSource.AUTO),
        NOW);
    pantry.upsert(
        USER_ID,
        new PantryItem(
            "expired-manual",
            new BigDecimal("100.0"),
            WEEK_1.minusWeeks(1),
            LocalDate.of(2026, 7, 10),
            PantryItemSource.MANUAL),
        NOW);

    ActiveShoppingList week1 =
        planList(
            WEEK_1,
            List.of(
                checkedItem("whey", "own-whey", 1, "190.0", true),
                checkedItem("eggs", "sp-eggs", 1, "480.0", true),
                checkedItem("salad", "sp-salad", 1, "150.0", true),
                checkedItem("oats", "sp-oats", 0, "240.0", true),
                checkedItem("sweet-potato", "sp-sp", 1, "500.0", false)));

    Catalog catalog =
        new Catalog(
            Map.of(
                "whey", food("whey", null, null, true),
                "eggs", food("eggs", "60.0", 21, false),
                "salad", food("salad", null, 5, false),
                "oats", food("oats", null, null, true),
                "sweet-potato", food("sweet-potato", null, 14, false)),
            Map.of("own-whey", ownProduct("own-whey", "sp-whey", "whey")),
            Map.of(
                "sp-whey", storeProduct("sp-whey", "whey", "1", "KG"),
                "sp-eggs", storeProduct("sp-eggs", "eggs", "12", "UD"),
                "sp-salad", storeProduct("sp-salad", "salad", "250", "G"),
                "sp-oats", storeProduct("sp-oats", "oats", "500", "G")));

    closer.closeIfNeeded(USER_ID, week1, WEEK_2, NOW, catalog);

    Map<String, PantryItem> result = pantry.itemsByFood();
    assertThat(result).containsOnlyKeys("whey", "eggs", "expired-manual");
    assertThat(result.get("whey").grams()).isEqualByComparingTo("810.0");
    assertThat(result.get("whey").expiresOn()).isNull();
    // 12 * 60 g = 720 g - 480 g = 240 g, caduca el 27 jul (6 jul + 21 d).
    assertThat(result.get("eggs").grams()).isEqualByComparingTo("240.0");
    assertThat(result.get("eggs").expiresOn()).isEqualTo(LocalDate.of(2026, 7, 27));
  }

  @Test
  void deductsConsumptionForEverySkippedWeekBetweenPreviousAndNext() {
    ActiveShoppingList week1 =
        planList(WEEK_1, List.of(checkedItem("whey", "sp-whey", 1, "190.0", true)));
    Catalog catalog =
        new Catalog(
            Map.of("whey", food("whey", null, null, true)),
            Map.of(),
            Map.of("sp-whey", storeProduct("sp-whey", "whey", "1", "KG")));

    // 3 semanas después (6 jul -> 27 jul): 1000 - 3 * 190 = 430 g.
    closer.closeIfNeeded(USER_ID, week1, WEEK_1.plusWeeks(3), NOW, catalog);

    assertThat(pantry.itemsByFood().get("whey").grams()).isEqualByComparingTo("430.0");
  }

  private static ActiveShoppingList planList(
      LocalDate weekStart, List<StoredShoppingListItem> items) {
    return new ActiveShoppingList(
        "list-1",
        weekStart,
        ShoppingListStatus.ACTIVE,
        null,
        items,
        NOW,
        ShoppingListSource.PLAN,
        PLAN_ID);
  }

  private static StoredShoppingListItem checkedItem(
      String foodId, String productId, int qty, String requiredGrams, boolean calculated) {
    BigDecimal deducted = qty == 0 ? new BigDecimal(requiredGrams) : BigDecimal.ZERO;
    return new StoredShoppingListItem(
        "item-" + foodId,
        new ShoppingListItem(
            productId,
            qty,
            qty == 0 ? BigDecimal.ZERO : BigDecimal.TEN,
            qty > 0,
            ShoppingUnit.UD,
            1,
            List.of(
                new ShoppingListItemUse(
                    DayOfWeek.MONDAY,
                    MealType.BREAKFAST,
                    "Desayuno",
                    null,
                    new BigDecimal(requiredGrams))),
            calculated,
            foodId,
            deducted));
  }

  private static CatalogFood food(
      String id, String unitWeight, Integer shelfLifeDays, boolean nonPerishable) {
    return new CatalogFood(
        id,
        id,
        null,
        100,
        BigDecimal.TEN,
        BigDecimal.TEN,
        BigDecimal.ONE,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        unitWeight == null ? null : new BigDecimal(unitWeight),
        shelfLifeDays,
        nonPerishable);
  }

  private static StoredShoppingProduct ownProduct(String id, String storeProductId, String foodId) {
    return new StoredShoppingProduct(
        id,
        new ShoppingProduct(
            id,
            null,
            null,
            BigDecimal.TEN,
            null,
            foodId,
            null,
            null,
            ShoppingCategory.OTROS,
            storeProductId));
  }

  private static CatalogStoreProduct storeProduct(
      String id, String foodId, String amount, String unit) {
    return new CatalogStoreProduct(
        id,
        "MERCADONA",
        id,
        foodId,
        amount + " " + unit,
        BigDecimal.TEN,
        null,
        ShoppingCategory.OTROS,
        null,
        null,
        null,
        null,
        null,
        new BigDecimal(amount),
        unit,
        true,
        null,
        null);
  }

  private static final class InMemoryPantryRepository implements PantryRepository {
    private final Map<String, StoredPantryItem> items = new LinkedHashMap<>();

    @Override
    public List<StoredPantryItem> findAllByOwner(UUID userId) {
      return List.copyOf(items.values());
    }

    @Override
    public Optional<StoredPantryItem> findByOwnerAndFood(UUID userId, String foodId) {
      return Optional.ofNullable(items.get(foodId));
    }

    @Override
    public StoredPantryItem upsert(UUID userId, PantryItem item, Instant updatedAt) {
      StoredPantryItem stored = new StoredPantryItem("p-" + item.foodId(), item, updatedAt);
      items.put(item.foodId(), stored);
      return stored;
    }

    @Override
    public boolean deleteByOwnerAndFood(UUID userId, String foodId) {
      return items.remove(foodId) != null;
    }

    Map<String, PantryItem> itemsByFood() {
      Map<String, PantryItem> out = new LinkedHashMap<>();
      items.forEach((foodId, stored) -> out.put(foodId, stored.item()));
      return out;
    }
  }
}
