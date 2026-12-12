package dev.diegobarrioh.forma.application;

import dev.diegobarrioh.forma.application.ShoppingListView.Entry;
import dev.diegobarrioh.forma.domain.FoodItem;
import dev.diegobarrioh.forma.domain.FoodLookup;
import dev.diegobarrioh.forma.domain.ShoppingCategory;
import dev.diegobarrioh.forma.domain.ShoppingListUncoveredItem;
import dev.diegobarrioh.forma.domain.StorePriceFreshness;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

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

  /**
   * Marca cada comida no cubierta con {@code coveredManually = true} cuando la lista activa incluye
   * al menos un artículo manual vinculado al mismo texto de aviso (issue #324).
   */
  List<ShoppingListUncoveredItem> annotateUncovered(
      List<ShoppingListUncoveredItem> uncovered, List<StoredShoppingListItem> items) {
    if (uncovered == null || uncovered.isEmpty()) {
      return List.of();
    }
    Set<String> coveredTexts = new HashSet<>();
    for (StoredShoppingListItem stored : items) {
      if (stored.item().isManual() && stored.item().uncoveredText() != null) {
        coveredTexts.add(normalizeUncoveredText(stored.item().uncoveredText()));
      }
    }
    if (coveredTexts.isEmpty()) {
      return uncovered;
    }
    return uncovered.stream()
        .map(
            entry ->
                entry.withCoveredManually(
                    coveredTexts.contains(normalizeUncoveredText(entry.text()))))
        .toList();
  }

  private static String normalizeUncoveredText(String text) {
    return text.trim().toLowerCase(Locale.ROOT);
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
    StoredShoppingProduct product = productId == null ? null : productsById.get(productId);
    CatalogStoreProduct storeProduct =
        productId == null
            ? null
            : PantryWeekCloser.resolveStoreProduct(productId, productsById, storeProductsById);
    String productName = resolveProductName(stored, product, storeProduct, foodLookup);
    ShoppingCategory category =
        product != null
            ? product.product().category()
            : (storeProduct != null ? storeProduct.category() : ShoppingCategory.OTROS);
    // Las raciones solo aparecen si el producto está enlazado a un alimento del catálogo (FOR-108).
    boolean linkedToFood = product != null && product.product().linkedFoodItemId() != null;
    Integer servings = linkedToFood ? stored.item().servings() : null;
    String productUrl =
        product != null
            ? product.product().url()
            : (storeProduct != null ? storeProduct.url() : null);
    BigDecimal unitPriceEur =
        product != null
            ? product.product().estimatedPriceEur()
            : (storeProduct != null ? storeProduct.priceEur() : null);
    // Coste en vivo desde el precio actual del producto × cantidad; cae a la instantánea guardada
    // solo si el producto ya no resuelve.
    BigDecimal estimatedCostEur =
        product != null || storeProduct != null
            ? (unitPriceEur == null
                ? null
                : unitPriceEur
                    .multiply(BigDecimal.valueOf(stored.item().quantity()))
                    .setScale(2, RoundingMode.HALF_UP))
            : stored.item().estimatedCostEur();
    String packageSize =
        product != null
            ? product.product().packageSize()
            : (storeProduct != null ? storeProduct.packageSize() : null);
    String resolvedFoodId =
        stored.item().foodId() != null
            ? stored.item().foodId()
            : (product != null
                ? product.product().linkedFoodItemId()
                : (storeProduct != null ? storeProduct.foodId() : null));
    String imageUrl = productId == null ? null : imageUrls.get(productId);
    if (imageUrl == null && storeProduct != null && storeProduct.imageUrl() != null) {
      imageUrl = storeProduct.imageUrl();
    }
    if (imageUrl == null && resolvedFoodId != null) {
      imageUrl = imageUrls.get("food:" + resolvedFoodId);
    }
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
        productAvailable,
        stored.item().origin());
  }

  private static String resolveProductName(
      StoredShoppingListItem stored,
      StoredShoppingProduct product,
      CatalogStoreProduct storeProduct,
      FoodLookup foodLookup) {
    if (stored.item().customName() != null) {
      return stored.item().customName();
    }
    if (product != null) {
      return product.product().name();
    }
    if (storeProduct != null) {
      return storeProduct.name();
    }
    String productId = stored.item().productId();
    return foodLookup.findById(productId).map(FoodItem::name).orElse(productId);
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
