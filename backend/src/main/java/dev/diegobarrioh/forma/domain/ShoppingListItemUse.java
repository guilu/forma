package dev.diegobarrioh.forma.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DayOfWeek;
import java.util.Objects;

/**
 * One planned usage of a {@link ShoppingListItem} during the week (issue #304): which day of the
 * week, which meal, optionally which recipe/dish, and how many grams that meal requires.
 *
 * <p>Framework-free value object (ADR-001). Stored at generation time alongside the item so the
 * displayed uses always match the exact quantities and packages generated for that list.
 *
 * @param dayOfWeek weekday within the planned week ({@link DayOfWeek#MONDAY} .. {@link
 *     DayOfWeek#SUNDAY})
 * @param mealType meal slot within the day
 * @param mealName display name of the meal from the plan (e.g. "Comida", "Desayuno")
 * @param dishName recipe/dish name when the ingredient comes from a recipe; {@code null} for direct
 *     food lines
 * @param grams required grams for this use, rounded to 1 decimal place ({@code > 0})
 */
public record ShoppingListItemUse(
    DayOfWeek dayOfWeek, MealType mealType, String mealName, String dishName, BigDecimal grams) {

  public ShoppingListItemUse {
    Objects.requireNonNull(dayOfWeek, "dayOfWeek must not be null");
    Objects.requireNonNull(mealType, "mealType must not be null");
    if (mealName == null || mealName.isBlank()) {
      throw new IllegalArgumentException("mealName must not be blank");
    }
    mealName = mealName.trim();
    dishName = (dishName == null || dishName.isBlank()) ? null : dishName.trim();
    if (grams == null || grams.signum() <= 0) {
      throw new IllegalArgumentException("grams must be > 0, was: " + grams);
    }
    grams = grams.setScale(1, RoundingMode.HALF_UP);
    if (grams.signum() <= 0) {
      throw new IllegalArgumentException("grams must be > 0 after rounding, was: " + grams);
    }
  }
}
