package dev.diegobarrioh.forma.delivery.shopping;

import dev.diegobarrioh.forma.application.AddManualShoppingItem;
import dev.diegobarrioh.forma.domain.ShoppingListItem;
import dev.diegobarrioh.forma.domain.ShoppingUnit;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Request body for {@code POST /api/v1/shopping/list/items} (issue #324): adds a manual item to the
 * active weekly shopping list from a store product, a catalog food, or free text.
 */
public record AddShoppingListItemRequest(
    String storeProductId,
    String foodId,
    @Size(max = ShoppingListItem.MAX_CUSTOM_NAME_LENGTH) String name,
    @NotNull @Min(1) Integer quantity,
    ShoppingUnit unit,
    @Size(max = 500) String uncoveredText) {

  AddManualShoppingItem toCommand() {
    return new AddManualShoppingItem(storeProductId, foodId, name, quantity, unit, uncoveredText);
  }
}
