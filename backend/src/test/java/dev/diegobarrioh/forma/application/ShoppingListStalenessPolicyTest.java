package dev.diegobarrioh.forma.application;

import static org.assertj.core.api.Assertions.assertThat;

import dev.diegobarrioh.forma.domain.MacroTargets;
import dev.diegobarrioh.forma.domain.MealType;
import dev.diegobarrioh.forma.domain.NutritionDayType;
import dev.diegobarrioh.forma.domain.NutritionTotals;
import dev.diegobarrioh.forma.domain.ShoppingListSource;
import dev.diegobarrioh.forma.domain.ShoppingListStatus;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Pruebas unitarias puras (sin Spring) de {@link ShoppingListStalenessPolicy} (issue #321). */
class ShoppingListStalenessPolicyTest {

  private static final UUID USER_ID = UUID.randomUUID();
  private static final UUID PLAN_A = UUID.randomUUID();
  private static final UUID PLAN_B = UUID.randomUUID();
  private static final LocalDate MONDAY = LocalDate.of(2026, 7, 6);
  private static final LocalDate WEDNESDAY = LocalDate.of(2026, 7, 8);
  private static final Instant GENERATED_AT = Instant.parse("2026-07-06T10:00:00Z");
  private static final PlannedWeekSource EMPTY_WEEK = (userId, date) -> Optional.empty();

  private final ShoppingListStalenessPolicy policy = new ShoppingListStalenessPolicy();

  @Test
  void planListIsFreshWhenSamePlanSameWeekAndNotEditedAfterGeneration() {
    ActiveShoppingList list = planList(MONDAY, PLAN_A);
    var activePlan =
        Optional.of(
            new PlannedWeekSource.PlanInfo(PLAN_A, "Plan A", GENERATED_AT.minusSeconds(60)));

    assertThat(policy.isStale(USER_ID, list, activePlan, EMPTY_WEEK, WEDNESDAY)).isFalse();
  }

  @Test
  void planListIsStaleWhenNoActivePlanDifferentPlanEditedLaterOrNewWeek() {
    ActiveShoppingList list = planList(MONDAY, PLAN_A);
    var samePlanOlder =
        Optional.of(
            new PlannedWeekSource.PlanInfo(PLAN_A, "Plan A", GENERATED_AT.minusSeconds(60)));
    var samePlanEdited =
        Optional.of(new PlannedWeekSource.PlanInfo(PLAN_A, "Plan A", GENERATED_AT.plusSeconds(60)));
    var otherPlan =
        Optional.of(
            new PlannedWeekSource.PlanInfo(PLAN_B, "Plan B", GENERATED_AT.minusSeconds(60)));

    assertThat(policy.isStale(USER_ID, list, Optional.empty(), EMPTY_WEEK, WEDNESDAY)).isTrue();
    assertThat(policy.isStale(USER_ID, list, otherPlan, EMPTY_WEEK, WEDNESDAY)).isTrue();
    assertThat(policy.isStale(USER_ID, list, samePlanEdited, EMPTY_WEEK, WEDNESDAY)).isTrue();
    assertThat(policy.isStale(USER_ID, list, samePlanOlder, EMPTY_WEEK, MONDAY.plusWeeks(1)))
        .isTrue();
  }

  @Test
  void catalogListIsFreshWithoutActivePlanOrWhenOlderPlanHasNoIngredientsThisWeek() {
    ActiveShoppingList list = catalogList(MONDAY);
    var olderPlan = new PlannedWeekSource.PlanInfo(PLAN_A, "Plan A", GENERATED_AT.minusSeconds(60));

    assertThat(policy.isStale(USER_ID, list, Optional.empty(), EMPTY_WEEK, WEDNESDAY)).isFalse();
    assertThat(policy.isStale(USER_ID, list, Optional.of(olderPlan), EMPTY_WEEK, WEDNESDAY))
        .isFalse();
  }

  @Test
  void catalogListIsStaleWhenActivePlanWasEditedLaterOrResolvesIngredientsForCurrentWeek() {
    ActiveShoppingList list = catalogList(MONDAY);
    var editedPlan = new PlannedWeekSource.PlanInfo(PLAN_A, "Plan A", GENERATED_AT.plusSeconds(60));
    var olderPlan = new PlannedWeekSource.PlanInfo(PLAN_A, "Plan A", GENERATED_AT.minusSeconds(60));
    PlannedWeekSource weekWithOats =
        (userId, date) ->
            Optional.of(new PlannedWeekSource.ActivePlanWeek(olderPlan, List.of(dayWithOats())));

    assertThat(policy.isStale(USER_ID, list, Optional.of(editedPlan), EMPTY_WEEK, WEDNESDAY))
        .isTrue();
    assertThat(policy.isStale(USER_ID, list, Optional.of(olderPlan), weekWithOats, WEDNESDAY))
        .isTrue();
  }

  private static ActiveShoppingList planList(LocalDate weekStart, UUID planId) {
    return new ActiveShoppingList(
        "list-1",
        weekStart,
        ShoppingListStatus.ACTIVE,
        null,
        List.of(),
        GENERATED_AT,
        ShoppingListSource.PLAN,
        planId);
  }

  private static ActiveShoppingList catalogList(LocalDate weekStart) {
    return new ActiveShoppingList(
        "list-1",
        weekStart,
        ShoppingListStatus.ACTIVE,
        null,
        List.of(),
        GENERATED_AT,
        ShoppingListSource.CATALOG,
        null);
  }

  private static ResolvedDay dayWithOats() {
    return new ResolvedDay(
        NutritionDayType.RUNNING,
        1,
        1,
        null,
        null,
        MacroTargets.none(),
        new NutritionTotals(0, 0, 0, 0),
        null,
        List.of(
            new ResolvedMeal(
                UUID.randomUUID(),
                MealType.BREAKFAST,
                "Desayuno",
                null,
                false,
                null,
                MacroTargets.none(),
                new NutritionTotals(0, 0, 0, 0),
                List.of(
                    new ResolvedItem(
                        "oats",
                        "Avena",
                        80.0,
                        new NutritionTotals(0, 0, 0, 0),
                        false,
                        null,
                        null)))));
  }
}
