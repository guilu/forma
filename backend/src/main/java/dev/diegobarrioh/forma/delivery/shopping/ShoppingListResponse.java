package dev.diegobarrioh.forma.delivery.shopping;

import dev.diegobarrioh.forma.application.ShoppingListView;
import java.math.BigDecimal;
import java.util.List;

/**
 * Response body for {@code GET /api/v1/shopping/list} (FOR-39): the weekly checklist with resolved
 * product names, ids, categories (FOR-106), unit/servings (FOR-108), a provider link-out {@code
 * productUrl} (FOR-109), and the budget, plus the list's {@code generatedAt} timestamp (FOR-108).
 * Also reused as the response for {@code POST .../regenerate} (FOR-109), since a regenerate
 * rebuilds the whole list. Delivery read model, distinct from the application view (ADR-005).
 */
public record ShoppingListResponse(
    String weekStartDate,
    String status,
    List<Item> items,
    Budget budget,
    String generatedAt,
    String source,
    String sourcePlanId,
    String sourcePlanName,
    boolean stale,
    List<UncoveredItem> uncovered) {

  public record Item(
      String id,
      String productId,
      String productName,
      String category,
      int quantity,
      boolean catalogued,
      BigDecimal estimatedCostEur,
      boolean checked,
      String unit,
      Integer servings,
      String productUrl,
      String packageSize,
      BigDecimal unitPriceEur,
      String imageUrl,
      BigDecimal requiredGrams,
      List<ItemUse> uses,
      boolean quantityCalculated) {}

  /** One planned day/meal usage for a shopping list item (issue #304). */
  public record ItemUse(
      String dayOfWeek, String mealType, String mealName, String dishName, BigDecimal grams) {}

  /** One planned meal or unresolved line not covered by this shopping list (issue #305). */
  public record UncoveredItem(
      String dayOfWeek, String mealType, String mealName, String reason, String text) {}

  /**
   * @param weeklyThresholdEur the FOR-152 plan cost-threshold constant (&lt;120 €/sem)
   * @param overThreshold whether {@code weeklyEur} exceeds {@code weeklyThresholdEur} (strictly),
   *     consumed by the dashboard signal (frontend batch, deferred) and FOR-150 rule 6
   */
  public record Budget(
      BigDecimal weeklyEur,
      BigDecimal monthlyEur,
      BigDecimal weeklyThresholdEur,
      boolean overThreshold) {}

  /** Maps the application view to its API read model. */
  public static ShoppingListResponse from(ShoppingListView view) {
    List<Item> items =
        view.items().stream()
            .map(
                entry ->
                    new Item(
                        entry.id(),
                        entry.productId(),
                        entry.productName(),
                        entry.category().name(),
                        entry.quantity(),
                        entry.catalogued(),
                        entry.estimatedCostEur(),
                        entry.checked(),
                        entry.unit().name(),
                        entry.servings(),
                        entry.productUrl(),
                        entry.packageSize(),
                        entry.unitPriceEur(),
                        entry.imageUrl(),
                        entry.requiredGrams(),
                        entry.uses().stream()
                            .map(
                                use ->
                                    new ItemUse(
                                        use.dayOfWeek().name(),
                                        use.mealType().name(),
                                        use.mealName(),
                                        use.dishName(),
                                        use.grams()))
                            .toList(),
                        entry.quantityCalculated()))
            .toList();
    List<UncoveredItem> uncovered =
        view.uncovered().stream()
            .map(
                entry ->
                    new UncoveredItem(
                        entry.dayOfWeek().name(),
                        entry.mealType().name(),
                        entry.mealName(),
                        entry.reason().name(),
                        entry.text()))
            .toList();
    Budget budget =
        new Budget(
            view.budget().weeklyEur(),
            view.budget().monthlyEur(),
            view.budget().weeklyThresholdEur(),
            view.budget().overThreshold());
    return new ShoppingListResponse(
        view.weekStartDate().toString(),
        view.status().name(),
        items,
        budget,
        // Nulo cuando la cuenta todavía no tiene lista: no se ha generado nada, y una fecha
        // inventada aquí saldría en pantalla como «Generada» al lado de «todavía no la has
        // generado».
        view.generatedAt() == null ? null : view.generatedAt().toString(),
        view.source() == null ? null : view.source().name(),
        view.sourcePlanId() == null ? null : view.sourcePlanId().toString(),
        view.sourcePlanName(),
        view.stale(),
        uncovered);
  }
}
