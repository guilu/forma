package dev.diegobarrioh.forma.application;

import dev.diegobarrioh.forma.application.ShoppingListView.Entry;
import dev.diegobarrioh.forma.domain.FoodItem;
import dev.diegobarrioh.forma.domain.FoodLookup;
import dev.diegobarrioh.forma.domain.ShoppingCategory;
import dev.diegobarrioh.forma.domain.StorePriceFreshness;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Proyecta artículos persistidos de la lista de la compra al modelo de lectura {@link Entry},
 * resolviendo nombre, categoría, coste en vivo, foto, frescura del precio y disponibilidad (issue
 * #321).
 *
 * <p>Pura y sin dependencias de Spring (ADR-001).
 */
final class ShoppingListEntryMapper {

  List<Entry> toEntries(
      List<StoredShoppingListItem> items,
      Map<String, StoredShoppingProduct> productsById,
      Map<String, CatalogStoreProduct> storeProductsById,
      FoodLookup foodLookup,
      Instant now,
      int priceStaleAfterDays) {
    Map<String, String> imageUrls = imageUrlsByProductOrFood(storeProductsById.values());
    return items.stream()
        .map(
            stored ->
                toEntry(
                    stored,
                    productsById,
                    storeProductsById,
                    imageUrls,
                    foodLookup,
                    now,
                    priceStaleAfterDays))
        .toList();
  }

  private static Entry toEntry(
      StoredShoppingListItem stored,
      Map<String, StoredShoppingProduct> productsById,
      Map<String, CatalogStoreProduct> storeProductsById,
      Map<String, String> imageUrls,
      FoodLookup foodLookup,
      Instant now,
      int priceStaleAfterDays) {
    String productId = stored.item().productId();
    StoredShoppingProduct product = productsById.get(productId);
    CatalogStoreProduct storeProduct =
        PantryWeekCloser.resolveStoreProduct(productId, productsById, storeProductsById);
    String productName =
        product != null
            ? product.product().name()
            : foodLookup.findById(productId).map(FoodItem::name).orElse(productId);
    ShoppingCategory category =
        product == null ? ShoppingCategory.OTROS : product.product().category();
    // Las raciones solo aparecen si el producto está enlazado a un alimento del catálogo (FOR-108).
    boolean linkedToFood = product != null && product.product().linkedFoodItemId() != null;
    Integer servings = linkedToFood ? stored.item().servings() : null;
    String productUrl = product == null ? null : product.product().url();
    // Coste en vivo desde el precio actual del producto × cantidad; cae a la instantánea guardada
    // solo si el producto ya no resuelve.
    BigDecimal estimatedCostEur =
        product == null
            ? stored.item().estimatedCostEur()
            : product.product().estimatedPriceEur() == null
                ? null
                : product
                    .product()
                    .estimatedPriceEur()
                    .multiply(BigDecimal.valueOf(stored.item().quantity()))
                    .setScale(2, RoundingMode.HALF_UP);
    String packageSize = product == null ? null : product.product().packageSize();
    BigDecimal unitPriceEur = product == null ? null : product.product().estimatedPriceEur();
    String imageUrl = imageUrls.get(productId);
    if (imageUrl == null && product != null && product.product().linkedFoodItemId() != null) {
      imageUrl = imageUrls.get("food:" + product.product().linkedFoodItemId());
    }
    String resolvedFoodId =
        stored.item().foodId() != null
            ? stored.item().foodId()
            : (product == null ? null : product.product().linkedFoodItemId());
    boolean hasPrice = unitPriceEur != null || estimatedCostEur != null;
    boolean refreshableFromStore =
        storeProduct != null
            && storeProduct.externalId() != null
            && !storeProduct.externalId().isBlank();
    StorePriceFreshness freshness =
        StorePriceFreshness.evaluate(
            hasPrice,
            storeProduct == null ? null : storeProduct.lastSyncedAt(),
            product == null ? null : product.product().lastCheckedAt(),
            refreshableFromStore,
            now,
            priceStaleAfterDays);
    boolean productAvailable = storeProduct == null || storeProduct.available();
    return new Entry(
        stored.id(),
        productId,
        productName,
        category,
        stored.item().quantity(),
        product != null,
        estimatedCostEur,
        stored.item().checked(),
        stored.item().unit(),
        servings,
        productUrl,
        packageSize,
        unitPriceEur,
        imageUrl,
        stored.item().requiredGrams(),
        stored.item().uses(),
        stored.item().quantityCalculated(),
        resolvedFoodId,
        stored.item().pantryDeductedGrams(),
        stored.item().isCoveredByPantry(),
        freshness.syncedAt(),
        freshness.ageDays(),
        freshness.stale(),
        productAvailable);
  }

  private static Map<String, String> imageUrlsByProductOrFood(
      Collection<CatalogStoreProduct> storeProducts) {
    Map<String, String> urls = new HashMap<>();
    for (CatalogStoreProduct sp : storeProducts) {
      if (sp.imageUrl() == null || sp.imageUrl().isBlank()) {
        continue;
      }
      urls.put(sp.id(), sp.imageUrl());
      if (sp.foodId() != null) {
        urls.putIfAbsent("food:" + sp.foodId(), sp.imageUrl());
      }
    }
    return urls;
  }
}
