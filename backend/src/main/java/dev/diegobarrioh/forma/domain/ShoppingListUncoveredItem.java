package dev.diegobarrioh.forma.domain;

import java.time.DayOfWeek;
import java.util.Objects;

/**
 * One planned meal or unresolved line that a plan-generated shopping list does not cover (issue
 * #305).
 *
 * <p>Framework-free value object (ADR-001). Stored at generation time alongside the list so the
 * warning matches the exact shopping list that was built; never turned into a purchasable item,
 * never given a price, and never included in the budget.
 *
 * @param dayOfWeek weekday within the planned week ({@link DayOfWeek#MONDAY} .. {@link
 *     DayOfWeek#SUNDAY})
 * @param mealType meal slot within the day
 * @param mealName display name of the meal from the plan (e.g. "Comida", "Merienda")
 * @param reason why this meal or line is not covered by the list
 * @param text human-readable text explaining what is missing (the meal's instructions or the
 *     unresolved reference)
 * @param coveredManually true when the active list contains at least one manual item linked to this
 *     uncovered notice (issue #324)
 */
public record ShoppingListUncoveredItem(
    DayOfWeek dayOfWeek,
    MealType mealType,
    String mealName,
    ShoppingListUncoveredReason reason,
    String text,
    boolean coveredManually) {

  public ShoppingListUncoveredItem(
      DayOfWeek dayOfWeek,
      MealType mealType,
      String mealName,
      ShoppingListUncoveredReason reason,
      String text) {
    this(dayOfWeek, mealType, mealName, reason, text, false);
  }

  public ShoppingListUncoveredItem {
    Objects.requireNonNull(dayOfWeek, "dayOfWeek must not be null");
    Objects.requireNonNull(mealType, "mealType must not be null");
    if (mealName == null || mealName.isBlank()) {
      throw new IllegalArgumentException("mealName must not be blank");
    }
    mealName = mealName.trim();
    Objects.requireNonNull(reason, "reason must not be null");
    if (text == null || text.isBlank()) {
      throw new IllegalArgumentException("text must not be blank");
    }
    text = text.trim();
  }

  /** Returns a copy of this entry with the given manual-coverage flag. */
  public ShoppingListUncoveredItem withCoveredManually(boolean value) {
    return new ShoppingListUncoveredItem(dayOfWeek, mealType, mealName, reason, text, value);
  }
}
