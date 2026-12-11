package dev.diegobarrioh.forma.application;

import static dev.diegobarrioh.forma.application.ShoppingListServiceTestBuilder.catalogFood;
import static dev.diegobarrioh.forma.application.ShoppingListServiceTestBuilder.ownProduct;
import static dev.diegobarrioh.forma.application.ShoppingListServiceTestBuilder.resolvedDay;
import static dev.diegobarrioh.forma.application.ShoppingListServiceTestBuilder.resolvedFoodItem;
import static dev.diegobarrioh.forma.application.ShoppingListServiceTestBuilder.resolvedMeal;
import static dev.diegobarrioh.forma.application.ShoppingListServiceTestBuilder.storeProduct;
import static org.assertj.core.api.Assertions.assertThat;

import dev.diegobarrioh.forma.application.ShoppingListPlanBuilder.Catalog;
import dev.diegobarrioh.forma.application.ShoppingListPlanBuilder.Result;
import dev.diegobarrioh.forma.domain.MealType;
import dev.diegobarrioh.forma.domain.NutritionTotals;
import dev.diegobarrioh.forma.domain.PantryItem;
import dev.diegobarrioh.forma.domain.PantryItemSource;
import dev.diegobarrioh.forma.domain.ShoppingListItem;
import dev.diegobarrioh.forma.domain.ShoppingListItemUse;
import dev.diegobarrioh.forma.domain.ShoppingListUncoveredItem;
import dev.diegobarrioh.forma.domain.ShoppingListUncoveredReason;
import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** Pruebas unitarias puras (sin Spring) de {@link ShoppingListPlanBuilder} (issue #321). */
class ShoppingListPlanBuilderTest {

  private static final LocalDate WEEK_START = LocalDate.of(2026, 7, 13);
  private final ShoppingListPlanBuilder builder = new ShoppingListPlanBuilder();

  @Test
  void returnsEmptyResultWhenDaysAreEmptyOrHaveNoPositiveGrams() {
    ResolvedDay instructionsOnly =
        resolvedDay(1, resolvedMeal(MealType.LUNCH, "Comida", "Comida libre", List.of()));

    assertThat(builder.build(List.of(), Catalog.EMPTY, Map.of(), WEEK_START))
        .isEqualTo(Result.EMPTY);
    assertThat(builder.build(List.of(instructionsOnly), Catalog.EMPTY, Map.of(), WEEK_START))
        .isEqualTo(Result.EMPTY);
  }

  @Test
  void ordersUsesMondayToSundayResolvesRecipesSelectsCheapestAvailableAndComputesUnitWeights() {
    ResolvedDay wednesday =
        resolvedDay(
            3,
            resolvedMeal(
                MealType.LUNCH,
                null,
                null,
                List.of(
                    recipeItem(
                        "Pollo con arroz",
                        List.of(
                            new ResolvedItem.IngredientNeed("chicken", 200),
                            new ResolvedItem.IngredientNeed("eggs", 360))))));
    ResolvedDay monday =
        resolvedDay(
            1,
            resolvedMeal(
                MealType.BREAKFAST,
                "Desayuno",
                null,
                List.of(resolvedFoodItem("chicken", 250), resolvedFoodItem("eggs", 480))));

    CatalogStoreProduct unavailableCheap =
        storeProduct("sp-unavail", "chicken", "500", "G", "1.00", false);
    CatalogStoreProduct bulkChicken = storeProduct("sp-bulk", "chicken", "1", "KG", "8.00", true);
    CatalogStoreProduct packChicken = storeProduct("sp-pack", "chicken", "500", "G", "3.50", true);
    CatalogStoreProduct eggsDozen = storeProduct("sp-eggs", "eggs", "12", "UD", "3.05", true);

    StoredShoppingProduct ownPack = ownProduct("own-pack", "sp-pack", "chicken", "3.20");
    CatalogFood eggsFood = catalogFood("eggs", "60.0", null, false);

    Result result =
        builder.build(
            List.of(wednesday, monday),
            new Catalog(
                List.of(unavailableCheap, bulkChicken, packChicken, eggsDozen),
                List.of(ownPack),
                Map.of("eggs", eggsFood)),
            Map.of(),
            WEEK_START);

    Map<String, ShoppingListItem> byFood = byFoodId(result);
    assertThat(byFood.get("chicken"))
        .satisfies(
            item -> {
              assertThat(item.productId()).isEqualTo("own-pack");
              assertThat(item.quantity()).isEqualTo(1);
              assertThat(item.estimatedCostEur()).isEqualByComparingTo("3.20");
              assertThat(item.quantityCalculated()).isTrue();
              assertThat(item.requiredGrams()).isEqualByComparingTo("450.0");
              assertThat(item.uses())
                  .containsExactly(
                      new ShoppingListItemUse(
                          DayOfWeek.MONDAY,
                          MealType.BREAKFAST,
                          "Desayuno",
                          null,
                          new BigDecimal("250.0")),
                      new ShoppingListItemUse(
                          DayOfWeek.WEDNESDAY,
                          MealType.LUNCH,
                          "Comida",
                          "Pollo con arroz",
                          new BigDecimal("200.0")));
            });
    // 840 g de huevos / 60 g por huevo = 14 huevos -> 2 docenas.
    assertThat(byFood.get("eggs"))
        .satisfies(
            item -> {
              assertThat(item.productId()).isEqualTo("sp-eggs");
              assertThat(item.quantity()).isEqualTo(2);
              assertThat(item.estimatedCostEur()).isEqualByComparingTo("6.10");
              assertThat(item.quantityCalculated()).isTrue();
            });
  }

  @Test
  void deductsPantryRespectingMidWeekExpiryAndMarksFullyCoveredItemsWithZeroQuantity() {
    ResolvedDay monday =
        resolvedDay(
            1,
            resolvedMeal(
                MealType.BREAKFAST,
                "Desayuno",
                null,
                List.of(resolvedFoodItem("oats", 100), resolvedFoodItem("egg-whites", 150))));
    ResolvedDay sunday =
        resolvedDay(
            7,
            resolvedMeal(
                MealType.BREAKFAST,
                "Desayuno",
                null,
                List.of(resolvedFoodItem("oats", 100), resolvedFoodItem("egg-whites", 150))));

    Catalog catalog =
        new Catalog(
            List.of(
                storeProduct("sp-oats", "oats", "500", "G", "1.30", true),
                storeProduct("sp-whites", "egg-whites", "1", "L", "2.85", true)),
            List.of(),
            Map.of());
    Map<String, PantryItem> pantry =
        Map.of(
            "oats",
            new PantryItem(
                "oats",
                new BigDecimal("500.0"),
                WEEK_START.minusWeeks(1),
                null,
                PantryItemSource.AUTO),
            // Caduca el jueves 16: cubre el uso del lunes (150 g), no el del domingo 19.
            "egg-whites",
            new PantryItem(
                "egg-whites",
                new BigDecimal("500.0"),
                WEEK_START.minusWeeks(1),
                LocalDate.of(2026, 7, 16),
                PantryItemSource.AUTO));

    Result result = builder.build(List.of(monday, sunday), catalog, pantry, WEEK_START);
    Map<String, ShoppingListItem> byFood = byFoodId(result);

    assertThat(byFood.get("oats"))
        .satisfies(
            item -> {
              assertThat(item.quantity()).isZero();
              assertThat(item.isCoveredByPantry()).isTrue();
              assertThat(item.pantryDeductedGrams()).isEqualByComparingTo("200.0");
              assertThat(item.estimatedCostEur()).isEqualByComparingTo("0.00");
              assertThat(item.quantityCalculated()).isTrue();
              assertThat(item.uses()).hasSize(2);
            });
    assertThat(byFood.get("egg-whites"))
        .satisfies(
            item -> {
              assertThat(item.quantity()).isEqualTo(1);
              assertThat(item.isCoveredByPantry()).isFalse();
              assertThat(item.pantryDeductedGrams()).isEqualByComparingTo("150.0");
              assertThat(item.estimatedCostEur()).isEqualByComparingTo("2.85");
            });
  }

  @Test
  void fallsBackToCustomOrUncataloguedProductAsUncalculatedAndCollectsAllUncoveredTypes() {
    ResolvedDay sunday =
        resolvedDay(
            7,
            resolvedMeal(MealType.LUNCH, "Comida", "Comida libre", List.of()),
            resolvedMeal(
                MealType.DINNER,
                "Cena",
                "Con fruta",
                List.of(
                    resolvedFoodItem("custom-food", 200),
                    resolvedFoodItem("missing-food", 150),
                    unresolvedItem(null, "receta-x"),
                    unresolvedItem("alimento-x", "alimento-x"))));

    StoredShoppingProduct custom = ownProduct("custom-1", null, "custom-food", "4.50");
    Result result =
        builder.build(
            List.of(sunday),
            new Catalog(List.of(), List.of(custom), Map.of()),
            Map.of(),
            WEEK_START);

    Map<String, ShoppingListItem> byFood = byFoodId(result);
    assertThat(byFood.get("custom-food"))
        .satisfies(
            item -> {
              assertThat(item.productId()).isEqualTo("custom-1");
              assertThat(item.quantity()).isEqualTo(1);
              assertThat(item.estimatedCostEur()).isEqualByComparingTo("4.50");
              assertThat(item.quantityCalculated()).isFalse();
            });
    assertThat(byFood.get("missing-food"))
        .satisfies(
            item -> {
              assertThat(item.productId()).isEqualTo("missing-food");
              assertThat(item.quantity()).isEqualTo(1);
              assertThat(item.estimatedCostEur()).isNull();
              assertThat(item.quantityCalculated()).isFalse();
            });
    assertThat(result.uncovered())
        .containsExactly(
            new ShoppingListUncoveredItem(
                DayOfWeek.SUNDAY,
                MealType.LUNCH,
                "Comida",
                ShoppingListUncoveredReason.INSTRUCTIONS_ONLY,
                "Comida libre"),
            new ShoppingListUncoveredItem(
                DayOfWeek.SUNDAY,
                MealType.DINNER,
                "Cena",
                ShoppingListUncoveredReason.INSTRUCTIONS_WITH_ITEMS,
                "Con fruta"),
            new ShoppingListUncoveredItem(
                DayOfWeek.SUNDAY,
                MealType.DINNER,
                "Cena",
                ShoppingListUncoveredReason.UNRESOLVED,
                "Receta no encontrada: receta-x"),
            new ShoppingListUncoveredItem(
                DayOfWeek.SUNDAY,
                MealType.DINNER,
                "Cena",
                ShoppingListUncoveredReason.UNRESOLVED,
                "Alimento no encontrado: alimento-x"));
  }

  @Test
  void catalogFingerprintIsDeterministicAndSensitiveOnlyToInputsUsedByTheWeek() {
    ResolvedDay monday =
        resolvedDay(
            1,
            resolvedMeal(
                MealType.BREAKFAST,
                "Desayuno",
                null,
                List.of(resolvedFoodItem("eggs", 360), resolvedFoodItem("oats", 200))));
    CatalogStoreProduct eggsDozen = storeProduct("sp-eggs", "eggs", "12", "UD", "3.05", true);
    CatalogStoreProduct oatsPack = storeProduct("sp-oats", "oats", "500", "G", "1.30", true);
    CatalogStoreProduct unusedStore = storeProduct("sp-rice", "rice", "1", "KG", "1.80", true);
    CatalogStoreProduct pricierOats = storeProduct("sp-oats-bio", "oats", "500", "G", "3.90", true);

    CatalogFood eggsFood = catalogFood("eggs", "60.0", 21, false);
    CatalogFood oatsFood = catalogFood("oats", null, null, true);
    CatalogFood riceFood = catalogFood("rice", null, null, true);

    Catalog baseCatalog =
        new Catalog(
            List.of(eggsDozen, oatsPack, unusedStore, pricierOats),
            List.of(),
            Map.of("eggs", eggsFood, "oats", oatsFood, "rice", riceFood));

    String baseFp =
        builder.fingerprint(List.of(monday), baseCatalog, Map.of(), WEEK_START).orElseThrow();
    assertThat(baseFp).matches("[0-9a-f]{64}");
    assertThat(builder.fingerprint(List.of(), baseCatalog, Map.of(), WEEK_START)).isEmpty();

    // Reordenar el catálogo o normalizar decimales (500.000 vs 500) produce la misma huella.
    Catalog reorderedAndTrailingZeros =
        new Catalog(
            List.of(
                pricierOats,
                unusedStore,
                storeProduct("sp-oats", "oats", "500.000", "g", "1.30", true),
                eggsDozen),
            List.of(),
            Map.of("oats", oatsFood, "eggs", catalogFood("eggs", "60.00", 21, false)));
    assertThat(
            builder
                .fingerprint(List.of(monday), reorderedAndTrailingZeros, Map.of(), WEEK_START)
                .orElseThrow())
        .isEqualTo(baseFp);

    // Cambiar catálogo no usado por la semana o un producto no elegido o solo el precio sin cambiar
    // de ganador NO mueve la huella.
    Catalog unrelatedChanges =
        new Catalog(
            List.of(
                storeProduct("sp-eggs", "eggs", "12", "UD", "3.40", true),
                oatsPack,
                storeProduct("sp-rice", "rice", "500", "G", "0.95", true),
                storeProduct("sp-oats-bio", "oats", "250", "G", "4.50", true)),
            List.of(),
            Map.of(
                "eggs", eggsFood,
                "oats", oatsFood,
                "rice", catalogFood("rice", "25.0", 30, false)));
    assertThat(
            builder
                .fingerprint(List.of(monday), unrelatedChanges, Map.of(), WEEK_START)
                .orElseThrow())
        .isEqualTo(baseFp);

    // 1. Cambiar los gramos pedidos de un alimento -> cambia la huella.
    ResolvedDay moreOats =
        resolvedDay(
            1,
            resolvedMeal(
                MealType.BREAKFAST,
                "Desayuno",
                null,
                List.of(resolvedFoodItem("eggs", 360), resolvedFoodItem("oats", 250))));
    assertThat(
            builder.fingerprint(List.of(moreOats), baseCatalog, Map.of(), WEEK_START).orElseThrow())
        .isNotEqualTo(baseFp);

    // 2. Cambiar el peso por unidad (incluso cuando sigue cabiendo en 1 docena) -> cambia la
    // huella.
    Catalog changedUnitWeight =
        new Catalog(
            List.of(eggsDozen, oatsPack),
            List.of(),
            Map.of("eggs", catalogFood("eggs", "55.0", 21, false), "oats", oatsFood));
    assertThat(
            builder
                .fingerprint(List.of(monday), changedUnitWeight, Map.of(), WEEK_START)
                .orElseThrow())
        .isNotEqualTo(baseFp);

    // 3. Cambiar la caducidad de un alimento usado -> cambia la huella.
    Catalog changedShelfLife =
        new Catalog(
            List.of(eggsDozen, oatsPack),
            List.of(),
            Map.of("eggs", catalogFood("eggs", "60.0", 14, false), "oats", oatsFood));
    assertThat(
            builder
                .fingerprint(List.of(monday), changedShelfLife, Map.of(), WEEK_START)
                .orElseThrow())
        .isNotEqualTo(baseFp);

    // 4. Cambiar el envase del producto elegido -> cambia la huella.
    Catalog changedPackage =
        new Catalog(
            List.of(eggsDozen, storeProduct("sp-oats", "oats", "1", "KG", "1.30", true)),
            List.of(),
            Map.of("eggs", eggsFood, "oats", oatsFood));
    assertThat(
            builder
                .fingerprint(List.of(monday), changedPackage, Map.of(), WEEK_START)
                .orElseThrow())
        .isNotEqualTo(baseFp);

    // 5. Cambiar el producto elegido (p. ej. aparece otro más barato) -> cambia la huella.
    Catalog cheaperAlternative =
        new Catalog(
            List.of(
                eggsDozen,
                oatsPack,
                storeProduct("sp-oats-cheap", "oats", "500", "G", "0.99", true)),
            List.of(),
            Map.of("eggs", eggsFood, "oats", oatsFood));
    assertThat(
            builder
                .fingerprint(List.of(monday), cheaperAlternative, Map.of(), WEEK_START)
                .orElseThrow())
        .isNotEqualTo(baseFp);
  }

  private static Map<String, ShoppingListItem> byFoodId(Result result) {
    return result.items().stream()
        .collect(Collectors.toMap(ShoppingListItem::foodId, Function.identity()));
  }

  private static ResolvedItem recipeItem(
      String label, List<ResolvedItem.IngredientNeed> ingredients) {
    return new ResolvedItem(
        null, label, 300, new NutritionTotals(0, 0, 0, 0), false, null, null, ingredients);
  }

  private static ResolvedItem unresolvedItem(String foodId, String unresolved) {
    return new ResolvedItem(
        foodId, unresolved, 0, new NutritionTotals(0, 0, 0, 0), false, null, unresolved);
  }
}
