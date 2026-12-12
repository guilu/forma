package dev.diegobarrioh.forma.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Map;
import java.util.Optional;

/**
 * Computes the weekly and monthly shopping budget for a {@link ShoppingList} (FOR-38, issue #307).
 *
 * <p>Pure, deterministic domain calculation (ADR-001). Produces two complementary weekly figures:
 *
 * <ul>
 *   <li><strong>Compra de esta semana ({@code weeklyEur})</strong>: what is actually paid at
 *       checkout this week ({@code unitPrice × item.quantity()}). Items covered by the pantry have
 *       {@code quantity = 0} and contribute zero.
 *   <li><strong>Coste de lo que comes esta semana ({@code weeklyConsumptionEur})</strong>: the real
 *       weekly cost of the nutrition plan ({@code requiredGrams × unitPrice / packageGrams}) across
 *       every plan item, whether bought this week or drawn from the pantry. Plan items without a
 *       known price or convertible package are omitted and counted in {@code
 *       consumptionOmittedItems}.
 * </ul>
 *
 * <p>The monthly estimate is {@code weeklyEur ×} {@value #MONTHLY_FACTOR_TEXT}. Amounts sum raw and
 * are rounded once to two decimals.
 *
 * <p><b>Cost threshold (FOR-152).</b> Every computed budget also carries the plan's single &lt;120
 * €/week cost threshold and an {@code overThreshold} signal — {@code true} only when {@code
 * weeklyEur} is <em>strictly greater than</em> {@value #WEEKLY_COST_THRESHOLD_EUR_TEXT} €.
 */
public final class ShoppingBudgetCalculator {

  static final String MONTHLY_FACTOR_TEXT = "4.33";
  private static final BigDecimal MONTHLY_FACTOR = new BigDecimal(MONTHLY_FACTOR_TEXT);

  /** Text form of {@link #WEEKLY_COST_THRESHOLD_EUR}, for javadoc {@code @value} substitution. */
  static final String WEEKLY_COST_THRESHOLD_EUR_TEXT = "120.00";

  /** The plan's single weekly cost threshold (FOR-152, Dashboard sheet target: "&lt;120 €/sem"). */
  public static final BigDecimal WEEKLY_COST_THRESHOLD_EUR =
      new BigDecimal(WEEKLY_COST_THRESHOLD_EUR_TEXT);

  private ShoppingBudgetCalculator() {}

  /**
   * Precio unitario del envase y contenido convertible en gramos de un producto (nullable cuando el
   * precio o el envase no constan o no se pueden convertir).
   */
  public record ProductPricing(BigDecimal unitPriceEur, BigDecimal packageGrams) {}

  /**
   * Budget for a list given only the current unit price per product id (without package gram
   * weights for per-gram consumption cost). Missing prices count as zero.
   */
  public static ShoppingBudget budget(ShoppingList list, Map<String, BigDecimal> unitPriceById) {
    Map<String, ProductPricing> pricing =
        unitPriceById.entrySet().stream()
            .collect(
                java.util.stream.Collectors.toMap(
                    Map.Entry::getKey, entry -> new ProductPricing(entry.getValue(), null)));
    return budgetWithConsumption(list, pricing);
  }

  /**
   * Budget for a list given unit prices and convertible package gram weights per product id:
   * computes both «compra de esta semana» and «coste de lo que comes esta semana» (issue #307).
   */
  public static ShoppingBudget budgetWithConsumption(
      ShoppingList list, Map<String, ProductPricing> pricingById) {
    BigDecimal weekly = BigDecimal.ZERO;
    BigDecimal consumptionSum = BigDecimal.ZERO;
    int pricedPlanItems = 0;
    int omittedPlanItems = 0;

    for (ShoppingListItem item : list.items()) {
      ProductPricing pricing = item.productId() == null ? null : pricingById.get(item.productId());
      BigDecimal unitPrice =
          Optional.ofNullable(pricing).map(ProductPricing::unitPriceEur).orElse(null);

      if (unitPrice != null && item.quantity() > 0) {
        weekly = weekly.add(unitPrice.multiply(BigDecimal.valueOf(item.quantity())));
      }

      if (item.isManual()) {
        continue;
      }

      BigDecimal requiredGrams = item.requiredGrams();
      if (requiredGrams != null && requiredGrams.signum() > 0) {
        BigDecimal packageGrams = pricing == null ? null : pricing.packageGrams();
        if (unitPrice != null && packageGrams != null && packageGrams.signum() > 0) {
          consumptionSum =
              consumptionSum.add(
                  unitPrice.multiply(requiredGrams).divide(packageGrams, 8, RoundingMode.HALF_UP));
          pricedPlanItems++;
        } else {
          omittedPlanItems++;
        }
      }
    }

    BigDecimal weeklyRounded = weekly.setScale(2, RoundingMode.HALF_UP);
    BigDecimal monthly = weekly.multiply(MONTHLY_FACTOR).setScale(2, RoundingMode.HALF_UP);
    boolean overThreshold = weeklyRounded.compareTo(WEEKLY_COST_THRESHOLD_EUR) > 0;
    BigDecimal consumptionRounded =
        pricedPlanItems > 0 ? consumptionSum.setScale(2, RoundingMode.HALF_UP) : null;
    return new ShoppingBudget(
        weeklyRounded,
        monthly,
        WEEKLY_COST_THRESHOLD_EUR,
        overThreshold,
        consumptionRounded,
        omittedPlanItems);
  }
}
