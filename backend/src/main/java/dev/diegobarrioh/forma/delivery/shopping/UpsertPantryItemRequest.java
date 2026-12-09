package dev.diegobarrioh.forma.delivery.shopping;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Request body for {@code PUT /api/v1/shopping/pantry/{foodId}} (issue #307): adds or manually
 * adjusts available grams of a food in the caller's pantry.
 *
 * @param grams available grams; required, strictly positive
 * @param addedOn optional date the stock entered the pantry; defaults to today on the backend when
 *     omitted
 */
public record UpsertPantryItemRequest(
    @NotNull @DecimalMin("0.1") BigDecimal grams, LocalDate addedOn) {}
