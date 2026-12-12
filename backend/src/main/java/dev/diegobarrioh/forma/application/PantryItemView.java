package dev.diegobarrioh.forma.application;

import dev.diegobarrioh.forma.domain.PantryConsumptionSource;
import dev.diegobarrioh.forma.domain.PantryItemSource;
import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Resolved read model for one pantry entry (issues #307, #325, #326), ready for 1:1 delivery
 * mapping.
 *
 * @param id persisted row id
 * @param foodId catalog food id
 * @param foodName display name resolved from {@code food_catalog}
 * @param grams available grams
 * @param addedOn date the stock entered the pantry
 * @param expiresOn computed expiry date, or {@code null} when non-perishable / no shelf life set
 * @param expired whether {@code expiresOn} is already before today (evaluated on the backend using
 *     {@code Clock})
 * @param expiringSoon whether the item is not yet expired and expires within the active warning
 *     window (default 3 days, evaluated on the backend using {@code Clock})
 * @param daysUntilExpiry full days from today until {@code expiresOn} ({@code 0} today, negative
 *     when already expired), or {@code null} when {@code expiresOn} is {@code null}
 * @param source {@code AUTO} (carryover from previous week) or {@code MANUAL} (user adjustment)
 * @param consumptionSource where the deducted consumption came from ({@code DIARY}, {@code PLAN},
 *     {@code MIXED}) for {@code AUTO} entries, or {@code null} for {@code MANUAL} entries (#325)
 * @param shelfLifeDays configured shelf life in days on {@code food_catalog}, or {@code null}
 * @param nonPerishable whether the food is marked as non-perishable on {@code food_catalog}
 */
public record PantryItemView(
    String id,
    String foodId,
    String foodName,
    BigDecimal grams,
    LocalDate addedOn,
    LocalDate expiresOn,
    boolean expired,
    boolean expiringSoon,
    Integer daysUntilExpiry,
    PantryItemSource source,
    PantryConsumptionSource consumptionSource,
    Integer shelfLifeDays,
    boolean nonPerishable) {

  public PantryItemView(
      String id,
      String foodId,
      String foodName,
      BigDecimal grams,
      LocalDate addedOn,
      LocalDate expiresOn,
      boolean expired,
      boolean expiringSoon,
      Integer daysUntilExpiry,
      PantryItemSource source,
      Integer shelfLifeDays,
      boolean nonPerishable) {
    this(
        id,
        foodId,
        foodName,
        grams,
        addedOn,
        expiresOn,
        expired,
        expiringSoon,
        daysUntilExpiry,
        source,
        null,
        shelfLifeDays,
        nonPerishable);
  }
}
