package dev.diegobarrioh.forma.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Domain unit tests for {@link ShoppingBudgetCalculator} (FOR-38): weekly sum, monthly ×4.33, empty
 * list, missing price, and reaction to price/quantity changes. Plain JUnit 5 + AssertJ (ADR-007).
 */
class ShoppingBudgetCalculatorTest {

  private static final Instant GENERATED_AT = Instant.parse("2026-07-06T08:00:00Z");

  private static ShoppingListItem item(String productId, int quantity) {
    return new ShoppingListItem(
        productId, quantity, new BigDecimal("0.00"), false, ShoppingUnit.UD, null);
  }

  private static ShoppingList list(ShoppingListItem... items) {
    return new ShoppingList(
        LocalDate.of(2026, 7, 6), ShoppingListStatus.ACTIVE, List.of(items), null, GENERATED_AT);
  }

  @Test
  void computesWeeklyAndMonthlyFromProductPrices() {
    ShoppingList list = list(item("p1", 2), item("p2", 1));
    Map<String, BigDecimal> prices =
        Map.of("p1", new BigDecimal("1.95"), "p2", new BigDecimal("3.90"));

    ShoppingBudget budget = ShoppingBudgetCalculator.budget(list, prices);

    // weekly = 1.95*2 + 3.90*1 = 7.80; monthly = 7.80 * 4.33 = 33.774 -> 33.77
    assertThat(budget.weeklyEur()).isEqualByComparingTo("7.80");
    assertThat(budget.monthlyEur()).isEqualByComparingTo("33.77");
  }

  @Test
  void emptyListIsZero() {
    ShoppingBudget budget = ShoppingBudgetCalculator.budget(list(), Map.of());

    assertThat(budget.weeklyEur()).isEqualByComparingTo("0.00");
    assertThat(budget.monthlyEur()).isEqualByComparingTo("0.00");
  }

  @Test
  void anItemWithNoKnownPriceContributesZero() {
    ShoppingList list = list(item("p1", 2), item("no-price", 5));
    Map<String, BigDecimal> prices = Map.of("p1", new BigDecimal("1.95"));

    // Only p1 counts: 1.95 * 2 = 3.90.
    assertThat(ShoppingBudgetCalculator.budget(list, prices).weeklyEur())
        .isEqualByComparingTo("3.90");
  }

  @Test
  void reflectsPriceChanges() {
    ShoppingList list = list(item("p1", 2), item("p2", 1));

    BigDecimal cheaper =
        ShoppingBudgetCalculator.budget(
                list, Map.of("p1", new BigDecimal("1.95"), "p2", new BigDecimal("3.90")))
            .weeklyEur();
    BigDecimal pricier =
        ShoppingBudgetCalculator.budget(
                list, Map.of("p1", new BigDecimal("2.50"), "p2", new BigDecimal("3.90")))
            .weeklyEur();

    assertThat(cheaper).isEqualByComparingTo("7.80");
    assertThat(pricier).isEqualByComparingTo("8.90");
  }

  // --- FOR-152: the < 120 €/week cost threshold (epic FOR-148 slice 4, Dashboard sheet target) ---

  @Test
  void everyBudgetCarriesTheOneHundredTwentyEuroThreshold() {
    ShoppingBudget budget = ShoppingBudgetCalculator.budget(list(), Map.of());

    assertThat(budget.weeklyThresholdEur()).isEqualByComparingTo("120.00");
  }

  @Test
  void aWeeklyTotalWellUnderTheThresholdIsNotOver() {
    ShoppingList list = list(item("p1", 2), item("p2", 1));
    Map<String, BigDecimal> prices =
        Map.of("p1", new BigDecimal("1.95"), "p2", new BigDecimal("3.90"));

    ShoppingBudget budget = ShoppingBudgetCalculator.budget(list, prices);

    assertThat(budget.weeklyEur()).isEqualByComparingTo("7.80");
    assertThat(budget.overThreshold()).isFalse();
  }

  @Test
  void aWeeklyTotalWellOverTheThresholdIsOver() {
    ShoppingList list = list(item("p1", 2));
    Map<String, BigDecimal> prices = Map.of("p1", new BigDecimal("75.00"));

    ShoppingBudget budget = ShoppingBudgetCalculator.budget(list, prices);

    assertThat(budget.weeklyEur()).isEqualByComparingTo("150.00");
    assertThat(budget.overThreshold()).isTrue();
  }

  @Test
  void exactlyOneHundredTwentyEurosIsNotOverPerTheExcelStrictlyGreaterThanRule() {
    // Excel Dashboard/Reglas rule is ">120 €", so exactly 120.00 stays OK (boundary documented in
    // specs/FOR-150/spec.md: "exactly ... 120 € — document inclusive/exclusive per the Excel").
    ShoppingList list = list(item("p1", 1));
    Map<String, BigDecimal> prices = Map.of("p1", new BigDecimal("120.00"));

    ShoppingBudget budget = ShoppingBudgetCalculator.budget(list, prices);

    assertThat(budget.weeklyEur()).isEqualByComparingTo("120.00");
    assertThat(budget.overThreshold()).isFalse();
  }

  @Test
  void oneCentOverOneHundredTwentyEurosIsOver() {
    ShoppingList list = list(item("p1", 1));
    Map<String, BigDecimal> prices = Map.of("p1", new BigDecimal("120.01"));

    ShoppingBudget budget = ShoppingBudgetCalculator.budget(list, prices);

    assertThat(budget.overThreshold()).isTrue();
  }

  @Test
  void separatesWeeklyPurchaseFromWeeklyPlanConsumptionCostAndCountsOmissions() {
    ShoppingListItem wheyCovered =
        new ShoppingListItem(
            "p-whey",
            0,
            BigDecimal.ZERO,
            false,
            ShoppingUnit.UD,
            6,
            List.of(
                new ShoppingListItemUse(
                    DayOfWeek.MONDAY, MealType.BREAKFAST, "Desayuno", null, new BigDecimal("190"))),
            true,
            "whey-protein",
            new BigDecimal("190"));
    ShoppingListItem oatsToBuy =
        new ShoppingListItem(
            "p-oats",
            1,
            new BigDecimal("1.60"),
            false,
            ShoppingUnit.UD,
            5,
            List.of(
                new ShoppingListItemUse(
                    DayOfWeek.MONDAY, MealType.BREAKFAST, "Desayuno", null, new BigDecimal("400"))),
            true,
            "oats",
            BigDecimal.ZERO);
    ShoppingListItem unconvertible =
        new ShoppingListItem(
            "p-sweet-potato",
            1,
            new BigDecimal("2.00"),
            false,
            ShoppingUnit.UD,
            2,
            List.of(
                new ShoppingListItemUse(
                    DayOfWeek.TUESDAY, MealType.LUNCH, "Comida", null, new BigDecimal("500"))),
            false,
            "sweet-potato",
            BigDecimal.ZERO);

    Map<String, ShoppingBudgetCalculator.ProductPricing> pricing =
        Map.of(
            "p-whey",
                new ShoppingBudgetCalculator.ProductPricing(
                    new BigDecimal("22.00"), new BigDecimal("1000")),
            "p-oats",
                new ShoppingBudgetCalculator.ProductPricing(
                    new BigDecimal("1.60"), new BigDecimal("800")),
            "p-sweet-potato",
                new ShoppingBudgetCalculator.ProductPricing(new BigDecimal("2.00"), null));

    ShoppingBudget budget =
        ShoppingBudgetCalculator.budgetWithConsumption(
            list(wheyCovered, oatsToBuy, unconvertible), pricing);

    // Compra esta semana: 0 € (whey cubierto) + 1.60 € (avena) + 2.00 € (boniato) = 3.60 €.
    assertThat(budget.weeklyEur()).isEqualByComparingTo("3.60");
    // Coste de lo que comes: 190/1000 * 22.00 (4.18) + 400/800 * 1.60 (0.80) = 4.98 €; omite 1.
    assertThat(budget.weeklyConsumptionEur()).isEqualByComparingTo("4.98");
    assertThat(budget.consumptionOmittedItems()).isEqualTo(1);
  }

  @Test
  void manualProductAddsToWeeklyPurchaseOnlyAndFreeTextAddsToNeither() {
    ShoppingListItem planOats =
        new ShoppingListItem(
            "p-oats",
            1,
            new BigDecimal("1.60"),
            false,
            ShoppingUnit.UD,
            5,
            List.of(
                new ShoppingListItemUse(
                    DayOfWeek.MONDAY, MealType.BREAKFAST, "Desayuno", null, new BigDecimal("400"))),
            true,
            "oats",
            BigDecimal.ZERO);
    ShoppingListItem manualCoffee =
        ShoppingListItem.manualProduct(
            "p-coffee", null, 2, new BigDecimal("7.00"), ShoppingUnit.UD, null);
    ShoppingListItem manualPaper =
        ShoppingListItem.manualText("Papel de cocina", 2, ShoppingUnit.UD, null);

    Map<String, ShoppingBudgetCalculator.ProductPricing> pricing =
        Map.of(
            "p-oats",
                new ShoppingBudgetCalculator.ProductPricing(
                    new BigDecimal("1.60"), new BigDecimal("800")),
            "p-coffee",
                new ShoppingBudgetCalculator.ProductPricing(
                    new BigDecimal("3.50"), new BigDecimal("250")));

    ShoppingBudget budget =
        ShoppingBudgetCalculator.budgetWithConsumption(
            list(planOats, manualCoffee, manualPaper), pricing);

    // Compra de esta semana: 1.60 € (plan) + 2 * 3.50 € (manual con precio) + 0 € (texto libre)
    assertThat(budget.weeklyEur()).isEqualByComparingTo("8.60");
    // Coste de lo que comes: solo el plan (400/800 * 1.60 = 0.80 €), sin omitir manuales.
    assertThat(budget.weeklyConsumptionEur()).isEqualByComparingTo("0.80");
    assertThat(budget.consumptionOmittedItems()).isZero();
  }
}
