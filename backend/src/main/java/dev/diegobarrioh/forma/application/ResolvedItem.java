package dev.diegobarrioh.forma.application;

import dev.diegobarrioh.forma.domain.NutritionTotals;
import java.util.List;

/**
 * One line of a planned meal, worked out against today's catalog (V53/V54).
 *
 * <p>{@link #grams} and {@link #totals} are computed on every read, never stored. That is the whole
 * point of the plan holding an {@code amount} and a portion rather than a frozen weight: a portion
 * corrected from 120 g to 125 g moves every plan that says "one medium banana", and a food whose
 * macros are corrected moves every plan that uses it.
 *
 * @param label what to call it — the food's name, or the dish's
 * @param grams how much it works out to
 * @param totals what it works out to, per today's catalog
 * @param optional whether this line can be skipped
 * @param notes free text from the plan ("a la plancha")
 * @param unresolved the id that could not be found, or null when everything resolved. A line whose
 *     food has gone is carried rather than thrown: the foreign key should make it impossible, and
 *     if it ever happens a day with one bad line should still render the rest
 * @param ingredients the underlying catalog foods and grams required by this line (one entry for a
 *     food item, or the scaled recipe ingredients for a dish)
 * @param foodGroupId the {@code food_group} this line is drawn with, or null when there is none to
 *     say: the food is unclassified or gone. For a dish it is the group of its heaviest ingredient
 */
public record ResolvedItem(
    /**
     * El alimento del catálogo que hay detrás de esta línea, o {@code null} cuando la línea es una
     * receta. Viaja para que la lista de la compra pueda casar lo que pide el plan con lo que vende
     * la tienda: el nombre no sirve para eso, porque «Copos de avena» y «Copos de avena Brüggen»
     * son la misma cosa escrita por dos sitios distintos.
     */
    String foodId,
    String label,
    double grams,
    NutritionTotals totals,
    boolean optional,
    String notes,
    String unresolved,
    List<IngredientNeed> ingredients,
    String foodGroupId) {

  /** One catalog food and its required grams for this planned line. */
  public record IngredientNeed(String foodId, double grams) {}

  public ResolvedItem(
      String foodId,
      String label,
      double grams,
      NutritionTotals totals,
      boolean optional,
      String notes,
      String unresolved) {
    this(
        foodId,
        label,
        grams,
        totals,
        optional,
        notes,
        unresolved,
        foodId == null ? List.of() : List.of(new IngredientNeed(foodId, grams)));
  }

  public ResolvedItem(
      String foodId,
      String label,
      double grams,
      NutritionTotals totals,
      boolean optional,
      String notes,
      String unresolved,
      List<IngredientNeed> ingredients) {
    this(foodId, label, grams, totals, optional, notes, unresolved, ingredients, null);
  }

  /** This line, drawn with the given food group. */
  public ResolvedItem withFoodGroup(String group) {
    return new ResolvedItem(
        foodId, label, grams, totals, optional, notes, unresolved, ingredients, group);
  }

  public ResolvedItem {
    ingredients = ingredients == null ? List.of() : List.copyOf(ingredients);
  }
}
