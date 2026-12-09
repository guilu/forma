package dev.diegobarrioh.forma.application;

import dev.diegobarrioh.forma.domain.GroceryQuantityCalculator;
import dev.diegobarrioh.forma.domain.ShoppingBudget;
import dev.diegobarrioh.forma.domain.ShoppingBudgetCalculator;
import dev.diegobarrioh.forma.domain.ShoppingList;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * Application use case computing a shopping list's dual budget (FOR-38, issue #307):
 *
 * <ul>
 *   <li>«Compra de esta semana»: current product unit price × quantity to buy.
 *   <li>«Coste de lo que comes esta semana»: plan required grams × (unit price / package grams),
 *       resolving package weights from {@link StoreProductRepository} and unit weights from {@link
 *       FoodCatalogRepository}; omits plan items lacking a price or convertible package.
 * </ul>
 *
 * <p>Resolves the caller's own products via {@link CurrentUserProvider} (ADR-012) and delegates all
 * arithmetic to the pure {@link ShoppingBudgetCalculator}.
 */
@Service
public class ShoppingBudgetService {

  private final ShoppingProductRepository productRepository;
  private final CurrentUserProvider currentUserProvider;
  private final StoreProductRepository storeProductRepository;
  private final FoodCatalogRepository foodCatalogRepository;

  public ShoppingBudgetService(
      ShoppingProductRepository productRepository, CurrentUserProvider currentUserProvider) {
    this(productRepository, currentUserProvider, null, null);
  }

  @Autowired
  public ShoppingBudgetService(
      ShoppingProductRepository productRepository,
      CurrentUserProvider currentUserProvider,
      StoreProductRepository storeProductRepository,
      FoodCatalogRepository foodCatalogRepository) {
    this.productRepository = productRepository;
    this.currentUserProvider = currentUserProvider;
    this.storeProductRepository = storeProductRepository;
    this.foodCatalogRepository = foodCatalogRepository;
  }

  /** Computes purchase + plan-consumption budget for a list using current product prices. */
  public ShoppingBudget budgetFor(ShoppingList list) {
    Map<String, CatalogStoreProduct> storeProductsById =
        storeProductRepository == null
            ? Map.of()
            : storeProductRepository.findAll(null).stream()
                .collect(Collectors.toMap(CatalogStoreProduct::id, p -> p, (a, b) -> a));

    Map<String, BigDecimal> unitWeightByFood = new HashMap<>();
    if (foodCatalogRepository != null) {
      for (CatalogFood food : foodCatalogRepository.findAll()) {
        if (food.unitWeightGrams() != null && food.unitWeightGrams().signum() > 0) {
          unitWeightByFood.put(food.id(), food.unitWeightGrams());
        }
      }
    }

    Map<String, ShoppingBudgetCalculator.ProductPricing> pricingById = new HashMap<>();
    for (StoredShoppingProduct stored :
        productRepository.findAllByOwner(currentUserProvider.currentUserId())) {
      BigDecimal unitPrice = stored.product().estimatedPriceEur();
      CatalogStoreProduct sp =
          stored.product().storeProductId() == null
              ? null
              : storeProductsById.get(stored.product().storeProductId());
      String foodId =
          sp != null && sp.foodId() != null ? sp.foodId() : stored.product().linkedFoodItemId();
      BigDecimal packageGrams = resolvePackageGrams(sp, foodId, unitWeightByFood).orElse(null);
      pricingById.put(
          stored.id(), new ShoppingBudgetCalculator.ProductPricing(unitPrice, packageGrams));
    }

    // Respaldo para artículos referenciados directamente por store_product.id antes de sincronizar.
    for (CatalogStoreProduct sp : storeProductsById.values()) {
      pricingById.putIfAbsent(
          sp.id(),
          new ShoppingBudgetCalculator.ProductPricing(
              sp.priceEur(), resolvePackageGrams(sp, sp.foodId(), unitWeightByFood).orElse(null)));
    }

    return ShoppingBudgetCalculator.budgetWithConsumption(list, pricingById);
  }

  private static Optional<BigDecimal> resolvePackageGrams(
      CatalogStoreProduct storeProduct, String foodId, Map<String, BigDecimal> unitWeightByFood) {
    if (storeProduct == null) {
      return Optional.empty();
    }
    return GroceryQuantityCalculator.packageGrams(
        storeProduct.packageAmount(),
        storeProduct.packageUnit(),
        foodId == null ? null : unitWeightByFood.get(foodId));
  }
}
