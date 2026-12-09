package dev.diegobarrioh.forma.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/**
 * One item in a weekly {@link ShoppingList} (FOR-37), per docs/domain-model.md's "ShoppingItem".
 *
 * <p>Framework-free (ADR-001). References a {@link ShoppingProduct} by its id (FOR-35/FOR-36)
 * rather than embedding it. {@code quantity} is flexible (units or package counts). {@code
 * estimatedCostEur} is stored here; FOR-38 may alternatively derive it from the product price ×
 * quantity. Being a record it is immutable — {@link #withChecked(boolean)} returns a copy with a
 * new checked state.
 *
 * @param productId stable id of a FOR-36 shopping product; required, non-blank
 * @param quantity number of units/packages; must be >= 1
 * @param estimatedCostEur estimated line cost in euros; nullable when unknown, otherwise
 *     non-negative
 * @param checked whether the item has been picked up
 * @param unit unit of measure for {@code quantity} (FOR-108); {@code null} defaults to {@link
 *     ShoppingUnit#UD} so old rows/callers stay backward compatible
 * @param servings number of servings this line item represents (FOR-108); nullable when not
 *     applicable (e.g. items not linked to a nutrition food), must be >= 1 when present
 * @param uses days, meals and grams from the nutrition plan where this item is used (issue #304);
 *     empty for catalog-fallback or manually-added items
 * @param quantityCalculated whether {@code quantity} was actually calculated from plan grams and
 *     product package/unit weight (or comes from a catalog-fallback / manual override); {@code
 *     false} means {@code quantity} is only a provisional placeholder and must be flagged in the UI
 *     (issue #306)
 */
public record ShoppingListItem(
    String productId,
    int quantity,
    BigDecimal estimatedCostEur,
    boolean checked,
    ShoppingUnit unit,
    Integer servings,
    List<ShoppingListItemUse> uses,
    boolean quantityCalculated) {

  public ShoppingListItem {
    if (productId == null || productId.isBlank()) {
      throw new IllegalArgumentException("productId must not be blank");
    }
    if (quantity < 1) {
      throw new IllegalArgumentException("quantity must be >= 1, was: " + quantity);
    }
    // Nulo es un precio que nadie ha dicho, y es distinto de cero: lo que el plan pide y la tienda
    // no tiene catalogado entra en la lista sin precio, para que se vea que falta, en vez de entrar
    // a 0,00 € y hacer creer que sale gratis. Negativo sigue sin significar nada.
    if (estimatedCostEur != null && estimatedCostEur.signum() < 0) {
      throw new IllegalArgumentException("estimatedCostEur must be >= 0, was: " + estimatedCostEur);
    }
    if (unit == null) {
      unit = ShoppingUnit.UD;
    }
    if (servings != null && servings < 1) {
      throw new IllegalArgumentException("servings must be >= 1 when present, was: " + servings);
    }
    uses = uses == null ? List.of() : List.copyOf(uses);
  }

  public ShoppingListItem(
      String productId,
      int quantity,
      BigDecimal estimatedCostEur,
      boolean checked,
      ShoppingUnit unit,
      Integer servings,
      List<ShoppingListItemUse> uses) {
    this(productId, quantity, estimatedCostEur, checked, unit, servings, uses, true);
  }

  public ShoppingListItem(
      String productId,
      int quantity,
      BigDecimal estimatedCostEur,
      boolean checked,
      ShoppingUnit unit,
      Integer servings) {
    this(productId, quantity, estimatedCostEur, checked, unit, servings, List.of(), true);
  }

  /** Returns a copy of this item with the given checked state. */
  public ShoppingListItem withChecked(boolean value) {
    return new ShoppingListItem(
        productId, quantity, estimatedCostEur, value, unit, servings, uses, quantityCalculated);
  }

  /**
   * Total grams required across all recorded plan uses, or {@code null} when this item has no plan
   * uses (catalog fallback or manually-added item).
   */
  public BigDecimal requiredGrams() {
    if (uses.isEmpty()) {
      return null;
    }
    return uses.stream()
        .map(ShoppingListItemUse::grams)
        .reduce(BigDecimal.ZERO, BigDecimal::add)
        .setScale(1, RoundingMode.HALF_UP);
  }
}
