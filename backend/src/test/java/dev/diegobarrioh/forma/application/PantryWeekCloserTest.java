package dev.diegobarrioh.forma.application;

import static dev.diegobarrioh.forma.application.ShoppingListServiceTestBuilder.catalogFood;
import static dev.diegobarrioh.forma.application.ShoppingListServiceTestBuilder.ownProduct;
import static dev.diegobarrioh.forma.application.ShoppingListServiceTestBuilder.storeProduct;
import static org.assertj.core.api.Assertions.assertThat;

import dev.diegobarrioh.forma.application.PantryWeekCloser.Catalog;
import dev.diegobarrioh.forma.domain.DiaryFoodConsumption;
import dev.diegobarrioh.forma.domain.MealType;
import dev.diegobarrioh.forma.domain.PantryConsumptionSource;
import dev.diegobarrioh.forma.domain.PantryItem;
import dev.diegobarrioh.forma.domain.PantryItemSource;
import dev.diegobarrioh.forma.domain.ShoppingListItem;
import dev.diegobarrioh.forma.domain.ShoppingListItemUse;
import dev.diegobarrioh.forma.domain.ShoppingListSource;
import dev.diegobarrioh.forma.domain.ShoppingListStatus;
import dev.diegobarrioh.forma.domain.ShoppingUnit;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** Pruebas unitarias puras (sin Spring) de {@link PantryWeekCloser} (issue #321). */
class PantryWeekCloserTest {

  private static final UUID USER_ID = UUID.randomUUID();
  private static final UUID PLAN_ID = UUID.randomUUID();
  private static final LocalDate WEEK_1 = LocalDate.of(2026, 7, 6);
  private static final LocalDate WEEK_2 = LocalDate.of(2026, 7, 13);
  private static final Instant NOW = Instant.parse("2026-07-13T08:00:00Z");

  private final InMemoryPantryRepository pantry = new InMemoryPantryRepository();
  private final PantryWeekCloser closer =
      new PantryWeekCloser(pantry, Clock.fixed(NOW, ZoneOffset.UTC));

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
                "whey", catalogFood("whey", null, null, true),
                "eggs", catalogFood("eggs", "60.0", 21, false),
                "salad", catalogFood("salad", null, 5, false),
                "oats", catalogFood("oats", null, null, true),
                "sweet-potato", catalogFood("sweet-potato", null, 14, false)),
            Map.of("own-whey", ownProduct("own-whey", "sp-whey", "whey", "10.00")),
            Map.of(
                "sp-whey", storeProduct("sp-whey", "whey", "1", "KG", "10.00", true),
                "sp-eggs", storeProduct("sp-eggs", "eggs", "12", "UD", "10.00", true),
                "sp-salad", storeProduct("sp-salad", "salad", "250", "G", "10.00", true),
                "sp-oats", storeProduct("sp-oats", "oats", "500", "G", "10.00", true)));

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
            Map.of("whey", catalogFood("whey", null, null, true)),
            Map.of(),
            Map.of("sp-whey", storeProduct("sp-whey", "whey", "1", "KG", "10.00", true)));

    // 3 semanas después (6 jul -> 27 jul): 1000 - 3 * 190 = 430 g.
    closer.closeIfNeeded(USER_ID, week1, WEEK_1.plusWeeks(3), NOW, catalog);

    assertThat(pantry.itemsByFood().get("whey").grams()).isEqualByComparingTo("430.0");
  }

  @Test
  void midWeekManualCorrectionResolvesUpdatedAtInClockZoneAndDeductsOnlyRemainingDays() {
    // 2026-07-08T22:30:00Z es ya jueves 2026-07-09 00:30 en Europe/Madrid.
    PantryWeekCloser madridCloser =
        new PantryWeekCloser(pantry, Clock.fixed(NOW, ZoneId.of("Europe/Madrid")));
    pantry.upsert(
        USER_ID,
        new PantryItem(
            "whey",
            new BigDecimal("800.0"),
            LocalDate.of(2026, 7, 9),
            null,
            PantryItemSource.MANUAL),
        Instant.parse("2026-07-08T22:30:00Z"));

    List<ShoppingListItemUse> dailyUses = dailyUses(30, 25, 25, 30, 30, 25, 25);
    ActiveShoppingList week1 =
        planList(WEEK_1, List.of(checkedItemWithUses("whey", "sp-whey", 1, dailyUses)));

    madridCloser.closeIfNeeded(USER_ID, week1, WEEK_2, NOW, wheyCatalog());

    PantryItem carried = pantry.itemsByFood().get("whey");
    assertThat(carried.grams()).isEqualByComparingTo("690.0");
    assertThat(carried.source()).isEqualTo(PantryItemSource.AUTO);
  }

  @Test
  void manualCorrectionMadeInNewWeekBeforeClosingIsLeftUntouched() {
    Instant mondayMorning = Instant.parse("2026-07-13T07:30:00Z");
    PantryItem freshManual =
        new PantryItem("whey", new BigDecimal("800.0"), WEEK_2, null, PantryItemSource.MANUAL);
    pantry.upsert(USER_ID, freshManual, mondayMorning);

    ActiveShoppingList week1 =
        planList(WEEK_1, List.of(checkedItem("whey", "sp-whey", 1, "190.0", true)));
    closer.closeIfNeeded(USER_ID, week1, WEEK_2, NOW, wheyCatalog());

    StoredPantryItem stored = pantry.findByOwnerAndFood(USER_ID, "whey").orElseThrow();
    assertThat(stored.item()).isEqualTo(freshManual);
    assertThat(stored.updatedAt()).isEqualTo(mondayMorning);
  }

  @Test
  void usesDiaryConsumptionForLoggedDaysOutOfPlanPantryFoodsAndIgnoresManualShoppingItems() {
    // Arroz solo en despensa (no en el plan de semana 1): 500 g disponibles.
    pantry.upsert(
        USER_ID,
        new PantryItem(
            "rice", new BigDecimal("500.0"), WEEK_1.minusWeeks(1), null, PantryItemSource.AUTO),
        NOW);

    // Pollo en el plan: 150 g lunes + 150 g jueves (envase 500 g, caducidad 10 d).
    // Artículo MANUAL de pollo en la lista no debe interferir ni contar como consumo.
    List<ShoppingListItemUse> chickenUses =
        List.of(
            new ShoppingListItemUse(
                DayOfWeek.MONDAY, MealType.LUNCH, "Comida", null, new BigDecimal("150")),
            new ShoppingListItemUse(
                DayOfWeek.THURSDAY, MealType.DINNER, "Cena", null, new BigDecimal("150")));
    StoredShoppingListItem manualChicken =
        new StoredShoppingListItem(
            "manual-1",
            ShoppingListItem.manualProduct(
                "sp-chicken", "chicken", 2, BigDecimal.TEN, ShoppingUnit.UD, null));
    ActiveShoppingList week1 =
        planList(
            WEEK_1,
            List.of(checkedItemWithUses("chicken", "sp-chicken", 1, chickenUses), manualChicken));

    Catalog catalog =
        new Catalog(
            Map.of(
                "chicken", catalogFood("chicken", null, 10, false),
                "rice", catalogFood("rice", null, null, true)),
            Map.of(),
            Map.of("sp-chicken", storeProduct("sp-chicken", "chicken", "500", "G", "5.00", true)));

    // Lunes: comió 150 g pollo; miércoles: 200 g arroz fuera del plan; jueves: registrado sin
    // pollo (cena saltada).
    DiaryFoodConsumption diary =
        DiaryFoodConsumption.builder()
            .addConsumption(WEEK_1, "chicken", new BigDecimal("150"))
            .addConsumption(WEEK_1.plusDays(2), "rice", new BigDecimal("200"))
            .recordLoggedDate(WEEK_1.plusDays(3))
            .build();
    PantryWeekCloser diaryCloser =
        new PantryWeekCloser(pantry, Clock.fixed(NOW, ZoneOffset.UTC), (owner, from, to) -> diary);

    diaryCloser.closeIfNeeded(USER_ID, week1, WEEK_2, NOW, catalog);

    Map<String, PantryItem> result = pantry.itemsByFood();
    assertThat(result.get("chicken").grams()).isEqualByComparingTo("350.0");
    assertThat(result.get("chicken").consumptionSource()).isEqualTo(PantryConsumptionSource.DIARY);
    assertThat(result.get("rice").grams()).isEqualByComparingTo("300.0");
    assertThat(result.get("rice").consumptionSource()).isEqualTo(PantryConsumptionSource.DIARY);
  }

  private static Catalog wheyCatalog() {
    return new Catalog(
        Map.of("whey", catalogFood("whey", null, null, true)),
        Map.of(),
        Map.of("sp-whey", storeProduct("sp-whey", "whey", "1", "KG", "10.00", true)));
  }

  private static List<ShoppingListItemUse> dailyUses(int... gramsByDay) {
    return IntStream.range(0, gramsByDay.length)
        .mapToObj(
            i ->
                new ShoppingListItemUse(
                    DayOfWeek.of(i + 1),
                    MealType.POST_WORKOUT,
                    "Post-entreno",
                    null,
                    BigDecimal.valueOf(gramsByDay[i])))
        .toList();
  }

  private static StoredShoppingListItem checkedItemWithUses(
      String foodId, String productId, int qty, List<ShoppingListItemUse> uses) {
    return new StoredShoppingListItem(
        "item-" + foodId,
        new ShoppingListItem(
            productId,
            qty,
            BigDecimal.TEN,
            qty > 0,
            ShoppingUnit.UD,
            uses.size(),
            uses,
            true,
            foodId,
            BigDecimal.ZERO));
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
