package dev.diegobarrioh.forma.application;

import static dev.diegobarrioh.forma.application.ShoppingListServiceTestBuilder.catalogFood;
import static dev.diegobarrioh.forma.application.ShoppingListServiceTestBuilder.resolvedDay;
import static dev.diegobarrioh.forma.application.ShoppingListServiceTestBuilder.resolvedFoodItem;
import static dev.diegobarrioh.forma.application.ShoppingListServiceTestBuilder.resolvedMeal;
import static dev.diegobarrioh.forma.application.ShoppingListServiceTestBuilder.storeProduct;
import static org.assertj.core.api.Assertions.assertThat;

import dev.diegobarrioh.forma.domain.MealType;
import dev.diegobarrioh.forma.domain.ShoppingListSource;
import dev.diegobarrioh.forma.domain.ShoppingListStatus;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * Pruebas unitarias puras (sin Spring) de {@link ShoppingListStalenessPolicy} (issues #321 y #322).
 */
class ShoppingListStalenessPolicyTest {

  private static final UUID USER_ID = UUID.randomUUID();
  private static final UUID PLAN_A = UUID.randomUUID();
  private static final UUID PLAN_B = UUID.randomUUID();
  private static final LocalDate MONDAY = LocalDate.of(2026, 7, 6);
  private static final LocalDate WEDNESDAY = LocalDate.of(2026, 7, 8);
  private static final Instant GENERATED_AT = Instant.parse("2026-07-06T10:00:00Z");
  private static final PlannedWeekSource EMPTY_WEEK = (userId, date) -> Optional.empty();

  private final ShoppingListStalenessPolicy policy = new ShoppingListStalenessPolicy();
  private final ShoppingListPlanBuilder planBuilder = new ShoppingListPlanBuilder();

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
  void legacyPlanListWithoutFingerprintIsNotMarkedStaleAndSkipsLazyCatalogLoad() {
    ActiveShoppingList legacyList = planList(MONDAY, PLAN_A, null);
    var activePlan =
        Optional.of(
            new PlannedWeekSource.PlanInfo(PLAN_A, "Plan A", GENERATED_AT.minusSeconds(60)));
    AtomicInteger lazyCalls = new AtomicInteger();
    var check =
        new ShoppingListStalenessPolicy.CatalogCheck(
            planBuilder,
            () -> {
              lazyCalls.incrementAndGet();
              return ShoppingListPlanBuilder.Catalog.EMPTY;
            },
            () -> {
              lazyCalls.incrementAndGet();
              return Map.of();
            });

    assertThat(policy.isStale(USER_ID, legacyList, activePlan, EMPTY_WEEK, WEDNESDAY, check))
        .isFalse();
    assertThat(lazyCalls.get()).isZero();
  }

  @Test
  void planListWithFingerprintDetectsCatalogDriftAndIgnoresUnrelatedCatalogChanges() {
    var planInfo = new PlannedWeekSource.PlanInfo(PLAN_A, "Plan A", GENERATED_AT.minusSeconds(60));
    List<ResolvedDay> initialDays = List.of(dayWithOats(80.0));
    var initialCatalog =
        new ShoppingListPlanBuilder.Catalog(
            List.of(storeProduct("sp-oats", "oats", "500", "G", "1.30", true)),
            List.of(),
            Map.of("oats", catalogFood("oats", null, null, true)));
    String storedFp =
        planBuilder.fingerprint(initialDays, initialCatalog, Map.of(), MONDAY).orElseThrow();
    ActiveShoppingList list = planList(MONDAY, PLAN_A, storedFp);

    PlannedWeekSource sameWeek =
        (userId, date) -> Optional.of(new PlannedWeekSource.ActivePlanWeek(planInfo, initialDays));

    // Misma huella -> fresca.
    assertThat(
            policy.isStale(
                USER_ID,
                list,
                Optional.of(planInfo),
                sameWeek,
                WEDNESDAY,
                catalogCheck(initialCatalog)))
        .isFalse();

    // Cambio en el catálogo que la semana no usa -> sigue fresca.
    var withUnrelatedProduct =
        new ShoppingListPlanBuilder.Catalog(
            List.of(
                storeProduct("sp-oats", "oats", "500", "G", "1.30", true),
                storeProduct("sp-rice", "rice", "1", "KG", "1.60", true)),
            List.of(),
            Map.of(
                "oats", catalogFood("oats", null, null, true),
                "rice", catalogFood("rice", "100.0", 30, false)));
    assertThat(
            policy.isStale(
                USER_ID,
                list,
                Optional.of(planInfo),
                sameWeek,
                WEDNESDAY,
                catalogCheck(withUnrelatedProduct)))
        .isFalse();

    // Cambio en el envase del producto elegido -> desfasada.
    var changedPackage =
        new ShoppingListPlanBuilder.Catalog(
            List.of(storeProduct("sp-oats", "oats", "1", "KG", "1.30", true)),
            List.of(),
            Map.of("oats", catalogFood("oats", null, null, true)));
    assertThat(
            policy.isStale(
                USER_ID,
                list,
                Optional.of(planInfo),
                sameWeek,
                WEDNESDAY,
                catalogCheck(changedPackage)))
        .isTrue();

    // Cambio en los gramos resueltos del plan (p. ej. receta o ración editada) -> desfasada.
    PlannedWeekSource heavierWeek =
        (userId, date) ->
            Optional.of(
                new PlannedWeekSource.ActivePlanWeek(planInfo, List.of(dayWithOats(120.0))));
    assertThat(
            policy.isStale(
                USER_ID,
                list,
                Optional.of(planInfo),
                heavierWeek,
                WEDNESDAY,
                catalogCheck(initialCatalog)))
        .isTrue();

    // Si la semana deja de aportar ingredientes -> desfasada.
    assertThat(
            policy.isStale(
                USER_ID,
                list,
                Optional.of(planInfo),
                EMPTY_WEEK,
                WEDNESDAY,
                catalogCheck(initialCatalog)))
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
            Optional.of(
                new PlannedWeekSource.ActivePlanWeek(olderPlan, List.of(dayWithOats(80.0))));

    assertThat(policy.isStale(USER_ID, list, Optional.of(editedPlan), EMPTY_WEEK, WEDNESDAY))
        .isTrue();
    assertThat(policy.isStale(USER_ID, list, Optional.of(olderPlan), weekWithOats, WEDNESDAY))
        .isTrue();
  }

  private ShoppingListStalenessPolicy.CatalogCheck catalogCheck(
      ShoppingListPlanBuilder.Catalog catalog) {
    return new ShoppingListStalenessPolicy.CatalogCheck(planBuilder, () -> catalog, Map::of);
  }

  private static ActiveShoppingList planList(LocalDate weekStart, UUID planId) {
    return planList(weekStart, planId, null);
  }

  private static ActiveShoppingList planList(
      LocalDate weekStart, UUID planId, String catalogFingerprint) {
    return new ActiveShoppingList(
        "list-1",
        weekStart,
        ShoppingListStatus.ACTIVE,
        null,
        List.of(),
        GENERATED_AT,
        ShoppingListSource.PLAN,
        planId,
        List.of(),
        catalogFingerprint);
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

  private static ResolvedDay dayWithOats(double grams) {
    return resolvedDay(
        1,
        resolvedMeal(
            MealType.BREAKFAST, "Desayuno", null, List.of(resolvedFoodItem("oats", grams))));
  }
}
