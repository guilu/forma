package dev.diegobarrioh.forma.application;

import dev.diegobarrioh.forma.domain.FoodShelfLife;
import dev.diegobarrioh.forma.domain.Preparation;
import dev.diegobarrioh.forma.domain.PrimaryMacro;
import java.math.BigDecimal;

/**
 * Read model for a persisted {@code food_catalog} row (FOR-173, ADR-011).
 *
 * <p>Deliberately separate from {@link dev.diegobarrioh.forma.domain.FoodItem}: {@code FoodItem}'s
 * compact constructor enforces {@code kcalPer100g > 0} and a required, non-nullable primitive
 * {@code defaultServingG > 0}. The persisted read model must faithfully carry a nullable {@code
 * servingSizeG} (ADR-011 allows null) without coupling persistence to the static nutrition domain's
 * validation/naming, mirroring FOR-172's {@code CatalogExercise} decision.
 *
 * @param id stable catalog id, verbatim from {@code domain.FoodCatalog}
 * @param name human-readable food name
 * @param servingSizeG a sensible default serving in grams; nullable
 * @param kcal energy per 100 g in kilocalories; not null
 * @param proteinG protein grams per 100 g; not null
 * @param carbsG carbohydrate grams per 100 g; not null
 * @param fatG fat grams per 100 g; not null
 * @param fiberG fibre grams per 100 g, or {@code null} if unknown (FOR-134, never fabricated)
 * @param sugarsG sugars grams per 100 g, or {@code null} if unknown
 * @param sodiumMg sodium milligrams per 100 g, or {@code null} if unknown
 * @param saturatedFatG saturated fat grams per 100 g, or {@code null} if unknown
 * @param foodGroupId the {@code food_group} this food is filed under, or {@code null} when nobody
 *     has classified it yet (V43 — a real state, not a missing value)
 * @param primaryMacro dominant macronutrient by calories, or {@code null} when none dominates
 * @param preparation whether macros are raw, cooked or as-is, or {@code null} when undecided
 * @param unitWeightGrams approximate weight of one physical unit in grams (e.g. 60 g per egg), or
 *     {@code null} when not applicable or unknown (V75, issue #306)
 * @param shelfLifeDays shelf life in days for perishable foods, or {@code null} when non-perishable
 *     or unknown (V76, issue #307)
 * @param nonPerishable whether this food does not expire in the pantry (V76, issue #307); {@code
 *     false} with {@code shelfLifeDays == null} means unknown (conservative: does not carry over)
 */
public record CatalogFood(
    String id,
    String name,
    BigDecimal servingSizeG,
    int kcal,
    BigDecimal proteinG,
    BigDecimal carbsG,
    BigDecimal fatG,
    BigDecimal fiberG,
    BigDecimal sugarsG,
    BigDecimal sodiumMg,
    BigDecimal saturatedFatG,
    String foodGroupId,
    PrimaryMacro primaryMacro,
    Preparation preparation,
    BigDecimal unitWeightGrams,
    Integer shelfLifeDays,
    boolean nonPerishable) {

  public CatalogFood(
      String id,
      String name,
      BigDecimal servingSizeG,
      int kcal,
      BigDecimal proteinG,
      BigDecimal carbsG,
      BigDecimal fatG,
      BigDecimal fiberG,
      BigDecimal sugarsG,
      BigDecimal sodiumMg,
      BigDecimal saturatedFatG,
      String foodGroupId,
      PrimaryMacro primaryMacro,
      Preparation preparation,
      BigDecimal unitWeightGrams) {
    this(
        id,
        name,
        servingSizeG,
        kcal,
        proteinG,
        carbsG,
        fatG,
        fiberG,
        sugarsG,
        sodiumMg,
        saturatedFatG,
        foodGroupId,
        primaryMacro,
        preparation,
        unitWeightGrams,
        null,
        false);
  }

  public CatalogFood(
      String id,
      String name,
      BigDecimal servingSizeG,
      int kcal,
      BigDecimal proteinG,
      BigDecimal carbsG,
      BigDecimal fatG,
      BigDecimal fiberG,
      BigDecimal sugarsG,
      BigDecimal sodiumMg,
      BigDecimal saturatedFatG,
      String foodGroupId,
      PrimaryMacro primaryMacro,
      Preparation preparation) {
    this(
        id,
        name,
        servingSizeG,
        kcal,
        proteinG,
        carbsG,
        fatG,
        fiberG,
        sugarsG,
        sodiumMg,
        saturatedFatG,
        foodGroupId,
        primaryMacro,
        preparation,
        null,
        null,
        false);
  }

  /** Shelf-life policy in the pantry domain vocabulary (issue #307). */
  public FoodShelfLife shelfLife() {
    return FoodShelfLife.from(nonPerishable, shelfLifeDays);
  }
}
