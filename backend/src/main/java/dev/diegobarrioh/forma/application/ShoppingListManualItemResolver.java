package dev.diegobarrioh.forma.application;

import dev.diegobarrioh.forma.domain.ShoppingListItem;
import dev.diegobarrioh.forma.domain.StoreProductSelector;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Reglas puras de resolución, coste y supervivencia de artículos manuales en la lista de la compra
 * semanal (issue #324).
 *
 * <p>Pura y sin dependencias de Spring ni de repositorios (ADR-001): encapsula la validación y
 * resolución contra el catálogo, el recálculo de coste al editar cantidades y la política de
 * conservación al regenerar dentro de la misma semana natural.
 */
final class ShoppingListManualItemResolver {

  static final int MAX_UNCOVERED_TEXT_LENGTH = 500;

  /**
   * Valida {@code command} y construye el {@link ShoppingListItem} manual listo para persistir.
   *
   * @throws ValidationException si la cantidad o la combinación de campos de entrada no es válida
   * @throws NotFoundException si el {@code storeProductId} o el {@code foodId} no existen en el
   *     catálogo
   */
  ShoppingListItem resolve(AddManualShoppingItem command, ShoppingListPlanBuilder.Catalog catalog) {
    Objects.requireNonNull(command, "command must not be null");
    validateCommand(command);
    ShoppingListPlanBuilder.Catalog resolvedCatalog =
        catalog == null ? ShoppingListPlanBuilder.Catalog.EMPTY : catalog;

    if (command.storeProductId() != null) {
      return resolveStoreProduct(command, resolvedCatalog);
    }
    if (command.foodId() != null) {
      return resolveFood(command, resolvedCatalog);
    }
    return ShoppingListItem.manualText(
        command.name(), command.quantity(), command.unit(), command.uncoveredText());
  }

  /**
   * Devuelve los ids de {@code store_product} cuyas referencias en {@code shopping_products}
   * conviene asegurar para el usuario antes de resolver el artículo manual.
   */
  List<String> storeProductIdsToEnsure(
      AddManualShoppingItem command, List<CatalogStoreProduct> allStoreProducts) {
    if (command == null || allStoreProducts == null || allStoreProducts.isEmpty()) {
      return List.of();
    }
    if (command.storeProductId() != null) {
      boolean exists =
          allStoreProducts.stream().anyMatch(sp -> sp.id().equals(command.storeProductId()));
      return exists ? List.of(command.storeProductId()) : List.of();
    }
    if (command.foodId() != null) {
      return allStoreProducts.stream()
          .filter(sp -> command.foodId().equals(sp.foodId()) && sp.available())
          .map(CatalogStoreProduct::id)
          .toList();
    }
    return List.of();
  }

  /**
   * Artículos manuales de la lista anterior que sobreviven a una regeneración: se conservan tal
   * cual (cantidad, marca de comprado y vínculo con no cubiertas) únicamente cuando la lista
   * anterior pertenece a la misma semana natural ({@code weekStartDate}). Al cambiar de semana no
   * se arrastran.
   */
  List<ShoppingListItem> survivingManualItems(
      Optional<ActiveShoppingList> previousList, LocalDate weekStartDate) {
    Objects.requireNonNull(weekStartDate, "weekStartDate must not be null");
    if (previousList == null || previousList.isEmpty()) {
      return List.of();
    }
    ActiveShoppingList previous = previousList.get();
    if (!previous.weekStartDate().equals(weekStartDate)) {
      return List.of();
    }
    return previous.items().stream()
        .map(StoredShoppingListItem::item)
        .filter(ShoppingListItem::isManual)
        .toList();
  }

  /**
   * Recalcula el coste estimado al cambiar la cantidad de un artículo manual. Devuelve {@code null}
   * para texto libre o productos/alimentos sin precio conocido.
   */
  BigDecimal recalculateManualCost(
      ShoppingListItem existing,
      int quantity,
      Map<String, StoredShoppingProduct> ownerProducts,
      Map<String, CatalogStoreProduct> storeProducts) {
    if (existing.productId() == null) {
      return null;
    }
    BigDecimal unitPrice = null;
    StoredShoppingProduct own = ownerProducts.get(existing.productId());
    if (own != null) {
      unitPrice = own.product().estimatedPriceEur();
    } else {
      CatalogStoreProduct sp = storeProducts.get(existing.productId());
      if (sp != null) {
        unitPrice = sp.priceEur();
      }
    }
    return lineCost(unitPrice, quantity);
  }

  private static void validateCommand(AddManualShoppingItem command) {
    if (command.quantity() < 1) {
      throw new ValidationException("La cantidad debe ser al menos 1.");
    }
    int sources =
        (command.storeProductId() != null ? 1 : 0)
            + (command.foodId() != null ? 1 : 0)
            + (command.name() != null ? 1 : 0);
    if (sources == 0) {
      throw new ValidationException(
          "Indica un producto del catálogo, un alimento o un nombre libre.");
    }
    if (sources > 1) {
      throw new ValidationException(
          "Indica solo una opción: producto de tienda, alimento o texto libre.");
    }
    if (command.name() != null
        && command.name().length() > ShoppingListItem.MAX_CUSTOM_NAME_LENGTH) {
      throw new ValidationException(
          "El nombre no puede superar los "
              + ShoppingListItem.MAX_CUSTOM_NAME_LENGTH
              + " caracteres.");
    }
    if (command.uncoveredText() != null
        && command.uncoveredText().length() > MAX_UNCOVERED_TEXT_LENGTH) {
      throw new ValidationException(
          "La referencia de comida no cubierta no puede superar los "
              + MAX_UNCOVERED_TEXT_LENGTH
              + " caracteres.");
    }
  }

  private static ShoppingListItem resolveStoreProduct(
      AddManualShoppingItem command, ShoppingListPlanBuilder.Catalog catalog) {
    CatalogStoreProduct sp =
        catalog.storeProducts().stream()
            .filter(candidate -> candidate.id().equals(command.storeProductId()))
            .findFirst()
            .orElseThrow(
                () ->
                    new NotFoundException(
                        "No existe el producto de tienda: " + command.storeProductId()));

    StoredShoppingProduct own =
        catalog.ownerProducts().stream()
            .filter(candidate -> sp.id().equals(candidate.product().storeProductId()))
            .findFirst()
            .orElse(null);

    String resolvedProductId = own != null ? own.id() : sp.id();
    BigDecimal unitPrice =
        own != null && own.product().estimatedPriceEur() != null
            ? own.product().estimatedPriceEur()
            : sp.priceEur();
    return ShoppingListItem.manualProduct(
        resolvedProductId,
        sp.foodId(),
        command.quantity(),
        lineCost(unitPrice, command.quantity()),
        command.unit(),
        command.uncoveredText());
  }

  private static ShoppingListItem resolveFood(
      AddManualShoppingItem command, ShoppingListPlanBuilder.Catalog catalog) {
    String foodId = command.foodId();
    CatalogFood food = catalog.foodsById().get(foodId);
    if (food == null) {
      throw new NotFoundException("No existe el alimento: " + foodId);
    }

    Map<String, StoredShoppingProduct> ownByStoreProduct =
        catalog.ownerProducts().stream()
            .filter(stored -> stored.product().storeProductId() != null)
            .collect(
                Collectors.toMap(
                    stored -> stored.product().storeProductId(),
                    stored -> stored,
                    (first, second) -> first));

    List<CatalogStoreProduct> available =
        catalog.storeProducts().stream()
            .filter(sp -> foodId.equals(sp.foodId()) && sp.available())
            .toList();

    BigDecimal unitWeight =
        food.unitWeightGrams() != null && food.unitWeightGrams().signum() > 0
            ? food.unitWeightGrams()
            : null;
    CatalogStoreProduct chosen =
        StoreProductSelector.selectBest(
                available,
                sp ->
                    new StoreProductSelector.Candidate(
                        sp.id(),
                        sp.packageAmount(),
                        sp.packageUnit(),
                        effectivePrice(sp, ownByStoreProduct),
                        sp.hasStoreOrigin()),
                BigDecimal.ONE,
                unitWeight)
            .orElse(null);

    if (chosen != null) {
      StoredShoppingProduct own = ownByStoreProduct.get(chosen.id());
      String resolvedProductId = own != null ? own.id() : chosen.id();
      BigDecimal unitPrice = effectivePrice(chosen, ownByStoreProduct);
      return ShoppingListItem.manualProduct(
          resolvedProductId,
          foodId,
          command.quantity(),
          lineCost(unitPrice, command.quantity()),
          command.unit(),
          command.uncoveredText());
    }

    StoredShoppingProduct custom =
        catalog.ownerProducts().stream()
            .filter(
                stored ->
                    stored.product().storeProductId() == null
                        && foodId.equals(stored.product().linkedFoodItemId()))
            .findFirst()
            .orElse(null);
    if (custom != null) {
      return ShoppingListItem.manualProduct(
          custom.id(),
          foodId,
          command.quantity(),
          lineCost(custom.product().estimatedPriceEur(), command.quantity()),
          command.unit(),
          command.uncoveredText());
    }

    return ShoppingListItem.manualProduct(
        foodId, foodId, command.quantity(), null, command.unit(), command.uncoveredText());
  }

  private static BigDecimal effectivePrice(
      CatalogStoreProduct product, Map<String, StoredShoppingProduct> ownByStoreProduct) {
    StoredShoppingProduct own = ownByStoreProduct.get(product.id());
    return own != null && own.product().estimatedPriceEur() != null
        ? own.product().estimatedPriceEur()
        : product.priceEur();
  }

  private static BigDecimal lineCost(BigDecimal unitPrice, int quantity) {
    return unitPrice == null
        ? null
        : unitPrice.multiply(BigDecimal.valueOf(quantity)).setScale(2, RoundingMode.HALF_UP);
  }
}
