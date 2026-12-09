package dev.diegobarrioh.forma.delivery.shopping;

import dev.diegobarrioh.forma.application.PantryItemView;
import java.math.BigDecimal;

/**
 * Response body for one pantry entry (issue #307), mapped 1:1 from {@link PantryItemView}.
 *
 * <p>Dates are serialized as ISO-8601 strings; {@code expiresOn} and {@code shelfLifeDays} stay
 * explicit JSON {@code null} when absent (FOR-134).
 */
public record PantryItemResponse(
    String id,
    String foodId,
    String foodName,
    BigDecimal grams,
    String addedOn,
    String expiresOn,
    boolean expired,
    String source,
    Integer shelfLifeDays,
    boolean nonPerishable) {

  public static PantryItemResponse from(PantryItemView view) {
    return new PantryItemResponse(
        view.id(),
        view.foodId(),
        view.foodName(),
        view.grams(),
        view.addedOn().toString(),
        view.expiresOn() == null ? null : view.expiresOn().toString(),
        view.expired(),
        view.source().name(),
        view.shelfLifeDays(),
        view.nonPerishable());
  }
}
