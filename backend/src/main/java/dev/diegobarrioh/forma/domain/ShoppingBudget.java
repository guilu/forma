package dev.diegobarrioh.forma.domain;

import java.math.BigDecimal;

/**
 * Estimated shopping budget (FOR-38, issue #307): separates «compra de esta semana» (what is paid
 * at checkout for whole packages bought this week) from «coste de lo que comes esta semana» (the
 * real weekly cost of the grams prescribed by the nutrition plan), plus the FOR-152 cost-threshold
 * signal.
 *
 * <p>Framework-free value produced by {@link ShoppingBudgetCalculator}. All euro amounts are
 * rounded to two decimals for display.
 *
 * @param weeklyEur «compra de esta semana» — estimated checkout cost for packages to buy this week
 * @param monthlyEur estimated monthly purchase cost (weekly × 4.33)
 * @param weeklyThresholdEur the weekly cost threshold plan constant ({@value
 *     ShoppingBudgetCalculator#WEEKLY_COST_THRESHOLD_EUR_TEXT} €)
 * @param overThreshold whether {@code weeklyEur} strictly exceeds {@code weeklyThresholdEur}
 * @param weeklyConsumptionEur «coste de lo que comes esta semana» — sum of {@code requiredGrams ×
 *     (unitPriceEur / packageGrams)} across plan items with a known price and convertible package;
 *     {@code null} when the list has no calculable plan consumption (e.g. catalog fallback or empty
 *     list)
 * @param consumptionOmittedItems count of plan items omitted from {@code weeklyConsumptionEur}
 *     because they lack a price or a convertible package size
 */
public record ShoppingBudget(
    BigDecimal weeklyEur,
    BigDecimal monthlyEur,
    BigDecimal weeklyThresholdEur,
    boolean overThreshold,
    BigDecimal weeklyConsumptionEur,
    int consumptionOmittedItems) {

  public ShoppingBudget {
    if (consumptionOmittedItems < 0) {
      throw new IllegalArgumentException(
          "consumptionOmittedItems must be >= 0, was: " + consumptionOmittedItems);
    }
  }

  public ShoppingBudget(
      BigDecimal weeklyEur,
      BigDecimal monthlyEur,
      BigDecimal weeklyThresholdEur,
      boolean overThreshold) {
    this(weeklyEur, monthlyEur, weeklyThresholdEur, overThreshold, null, 0);
  }
}
