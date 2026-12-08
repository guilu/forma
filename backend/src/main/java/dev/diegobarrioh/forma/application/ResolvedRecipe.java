package dev.diegobarrioh.forma.application;

import dev.diegobarrioh.forma.domain.NutritionTotals;
import java.util.List;

/**
 * A recipe together with what it works out to nutritionally (V52) and an optional estimated cost
 * derived from the store product catalog.
 */
public record ResolvedRecipe(
    Recipe recipe,
    NutritionTotals total,
    NutritionTotals perServing,
    List<String> unknownFoodIds,
    Double estimatedCostEur,
    Double costPerServingEur) {

  public ResolvedRecipe(
      Recipe recipe,
      NutritionTotals total,
      NutritionTotals perServing,
      List<String> unknownFoodIds) {
    this(recipe, total, perServing, unknownFoodIds, null, null);
  }
}
