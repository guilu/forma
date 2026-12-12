package dev.diegobarrioh.forma.application;

import static org.assertj.core.api.Assertions.assertThat;

import dev.diegobarrioh.forma.domain.DiaryFoodConsumption;
import dev.diegobarrioh.forma.domain.KeyNutrientTotals;
import dev.diegobarrioh.forma.domain.MacroTargets;
import dev.diegobarrioh.forma.domain.MealLogEntry;
import dev.diegobarrioh.forma.domain.MealType;
import dev.diegobarrioh.forma.domain.NutritionTotals;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Pruebas unitarias puras (sin Spring) de {@link MealLogFoodConsumptionReader} (issue #325). */
class MealLogFoodConsumptionReaderTest {

  private static final UUID USER_ID = UUID.randomUUID();
  private static final LocalDate MON = LocalDate.of(2026, 7, 6);
  private static final LocalDate TUE = LocalDate.of(2026, 7, 7);
  private static final LocalDate WED = LocalDate.of(2026, 7, 8);
  private static final LocalDate NEXT_MON = LocalDate.of(2026, 7, 13);
  private static final NutritionTotals ZERO_MACROS = new NutritionTotals(0, 0, 0, 0);

  @Test
  void resolvesMarkedPlannedMealsDeduplicatedPerDayRecipesAndOutOfPlanEntries() {
    UUID lunchMealId = UUID.randomUUID();
    UUID dinnerMealId = UUID.randomUUID();

    // Comida del plan con un ingrediente directo + una receta con dos ingredientes.
    ResolvedMeal lunch =
        new ResolvedMeal(
            lunchMealId,
            MealType.LUNCH,
            "Comida",
            null,
            false,
            null,
            MacroTargets.none(),
            ZERO_MACROS,
            List.of(
                new ResolvedItem("chicken", "Pollo", 150.0, ZERO_MACROS, false, null, null),
                new ResolvedItem(
                    null,
                    "Bol arroz",
                    200.0,
                    ZERO_MACROS,
                    false,
                    null,
                    null,
                    List.of(
                        new ResolvedItem.IngredientNeed("rice", 80.0),
                        new ResolvedItem.IngredientNeed("olive-oil", 10.0)))));
    ResolvedMeal dinner =
        new ResolvedMeal(
            dinnerMealId,
            MealType.DINNER,
            "Cena",
            null,
            false,
            null,
            MacroTargets.none(),
            ZERO_MACROS,
            List.of(new ResolvedItem("chicken", "Pollo", 150.0, ZERO_MACROS, false, null, null)));

    List<StoredMealLogEntry> logged =
        List.of(
            // Lunes: comida marcada dos veces (debe deduplicarse a una vez) + 200 g de arroz fuera
            // del plan.
            stored(plannedEntry(MON, MealType.LUNCH, lunchMealId)),
            stored(plannedEntry(MON, MealType.LUNCH, lunchMealId)),
            stored(outOfPlanCatalog(MON, MealType.DINNER, "rice", 200)),
            // Martes: entrada libre sin food_item_id -> el día cuenta como registrado (0 g).
            stored(MealLogEntry.freeEntry(TUE, MealType.DINNER, "Restaurante", ZERO_MACROS)),
            // Miércoles: cena marcada + entrada legacy fuera del plan sin quantity_g (se ignora).
            stored(plannedEntry(WED, MealType.DINNER, dinnerMealId)),
            stored(new MealLogEntry(WED, MealType.SNACK, "Avena antigua", "oats", ZERO_MACROS)));

    MealLogFoodConsumptionReader reader =
        new MealLogFoodConsumptionReader(
            stubMealLogRepository(logged),
            (owner, mealIds) -> Map.of(lunchMealId, lunch, dinnerMealId, dinner));

    DiaryFoodConsumption result = reader.consumptionBetween(USER_ID, MON, NEXT_MON);

    assertThat(result.loggedDates()).containsExactlyInAnyOrder(MON, TUE, WED);
    assertThat(result.hasLogsOn(LocalDate.of(2026, 7, 9))).isFalse();
    assertThat(result.gramsOn(MON, "chicken")).isEqualByComparingTo("150.0");
    assertThat(result.gramsOn(MON, "rice")).isEqualByComparingTo("280.0");
    assertThat(result.gramsOn(MON, "olive-oil")).isEqualByComparingTo("10.0");
    assertThat(result.gramsOn(TUE, "chicken")).isEqualByComparingTo("0");
    assertThat(result.gramsOn(WED, "chicken")).isEqualByComparingTo("150.0");
    assertThat(result.gramsOn(WED, "oats")).isEqualByComparingTo("0");
  }

  @Test
  void returnsEmptyWithoutLookingUpPlannedMealsWhenNoLogsExistOrRangeIsEmpty() {
    boolean[] lookupCalled = {false};
    MealLogFoodConsumptionReader reader =
        new MealLogFoodConsumptionReader(
            stubMealLogRepository(List.of()),
            (owner, ids) -> {
              lookupCalled[0] = true;
              return Map.of();
            });

    assertThat(reader.consumptionBetween(USER_ID, MON, NEXT_MON).isEmpty()).isTrue();
    assertThat(reader.consumptionBetween(USER_ID, NEXT_MON, MON).isEmpty()).isTrue();
    assertThat(lookupCalled[0]).isFalse();
  }

  private static StoredMealLogEntry stored(MealLogEntry entry) {
    return new StoredMealLogEntry(UUID.randomUUID().toString(), entry);
  }

  private static MealLogEntry plannedEntry(LocalDate date, MealType type, UUID plannedMealId) {
    return MealLogEntry.freeEntry(date, type, "Plan", ZERO_MACROS).withPlannedMeal(plannedMealId);
  }

  private static MealLogEntry outOfPlanCatalog(
      LocalDate date, MealType type, String foodId, int grams) {
    return new MealLogEntry(
        date, type, foodId, foodId, ZERO_MACROS, KeyNutrientTotals.empty(), null, grams);
  }

  private static MealLogRepository stubMealLogRepository(List<StoredMealLogEntry> entries) {
    return new MealLogRepository() {
      @Override
      public List<StoredMealLogEntry> findByOwnerAndDate(UUID userId, LocalDate date) {
        return entries.stream().filter(e -> e.entry().date().equals(date)).toList();
      }

      @Override
      public List<StoredMealLogEntry> findByOwnerAndDateRange(
          UUID userId, LocalDate fromInclusive, LocalDate toExclusive) {
        return entries.stream()
            .filter(
                e ->
                    !e.entry().date().isBefore(fromInclusive)
                        && e.entry().date().isBefore(toExclusive))
            .toList();
      }

      @Override
      public StoredMealLogEntry save(UUID userId, MealLogEntry entry) {
        throw new UnsupportedOperationException();
      }

      @Override
      public boolean updateManual(UUID userId, UUID id, MealLogEntry entry) {
        throw new UnsupportedOperationException();
      }

      @Override
      public boolean deleteManual(UUID userId, UUID id) {
        throw new UnsupportedOperationException();
      }

      @Override
      public void deleteByOwnerDateAndPlannedMeal(UUID userId, LocalDate date, UUID plannedMealId) {
        throw new UnsupportedOperationException();
      }
    };
  }
}
