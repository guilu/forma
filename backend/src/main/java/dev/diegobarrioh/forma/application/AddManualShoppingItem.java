package dev.diegobarrioh.forma.application;

import dev.diegobarrioh.forma.domain.ShoppingUnit;

/**
 * Comando para añadir un artículo manual a la lista de la compra activa (issue #324).
 *
 * <p>Debe indicar exactamente una fuente: un producto del catálogo de tienda ({@code
 * storeProductId}), un alimento del catálogo ({@code foodId}) o un texto libre ({@code name}).
 * Opcionalmente puede vincularse al texto de una comida no cubierta ({@code uncoveredText}) cuando
 * se añade desde el aviso #305.
 */
public record AddManualShoppingItem(
    String storeProductId,
    String foodId,
    String name,
    int quantity,
    ShoppingUnit unit,
    String uncoveredText) {

  public AddManualShoppingItem {
    storeProductId = normalize(storeProductId);
    foodId = normalize(foodId);
    name = normalize(name);
    unit = unit == null ? ShoppingUnit.UD : unit;
    uncoveredText = normalize(uncoveredText);
  }

  private static String normalize(String value) {
    return value == null || value.isBlank() ? null : value.trim();
  }
}
