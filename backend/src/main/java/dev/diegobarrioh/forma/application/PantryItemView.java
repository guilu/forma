package dev.diegobarrioh.forma.application;

import dev.diegobarrioh.forma.domain.PantryItemSource;
import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Resolved read model for one pantry entry (issue #307), ready for 1:1 delivery mapping.
 *
 * @param id persisted row id
 * @param foodId catalog food id
 * @param foodName display name resolved from {@code food_catalog}
 * @param grams available grams
 * @param addedOn date the stock entered the pantry
 * @param expiresOn computed expiry date, or {@code null} when non-perishable / no shelf life set
 * @param expired whether {@code expiresOn} is already before today (evaluated on the backend using
 *     {@code Clock})
 * @param source {@code AUTO} (carryover from previous week) or {@code MANUAL} (user adjustment)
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
    PantryItemSource source,
    Integer shelfLifeDays,
    boolean nonPerishable) {}
