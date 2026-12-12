package dev.diegobarrioh.forma.application;

import dev.diegobarrioh.forma.domain.FoodLookup;
import dev.diegobarrioh.forma.domain.MacroTargets;
import dev.diegobarrioh.forma.domain.MealType;
import dev.diegobarrioh.forma.domain.NutritionDayType;
import dev.diegobarrioh.forma.domain.NutritionTotals;
import dev.diegobarrioh.forma.domain.PantryItem;
import dev.diegobarrioh.forma.domain.ShoppingCategory;
import dev.diegobarrioh.forma.domain.ShoppingProduct;
import dev.diegobarrioh.forma.domain.StorePriceFreshness;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Builder compartido de tests para construir {@link ShoppingListService} con su único constructor
 * sin duplicar dependencias opcionales en cada prueba (issue #321).
 */
final class ShoppingListServiceTestBuilder {

  private static final PlannedWeekSource NO_ACTIVE_PLAN = (userId, date) -> Optional.empty();
  private static final FoodLookup EMPTY_FOOD_LOOKUP = foodId -> Optional.empty();
  private static final FoodCatalogRepository EMPTY_FOOD_CATALOG = foodCatalogOf(List.of());
  private static final PantryRepository EMPTY_PANTRY = emptyPantryRepository();

  private final ShoppingListRepository listRepository;
  private final ShoppingProductRepository productRepository;
  private final CurrentUserProvider currentUserProvider;
  private ShoppingBudgetService budgetService;
  private StoreProductRepository storeProductRepository = storeCatalogOf(List.of());
  private PlannedWeekSource plannedWeek = NO_ACTIVE_PLAN;
  private FoodLookup foodLookup = EMPTY_FOOD_LOOKUP;
  private Clock clock = Clock.systemDefaultZone();
  private FoodCatalogRepository foodCatalogRepository = EMPTY_FOOD_CATALOG;
  private PantryRepository pantryRepository = EMPTY_PANTRY;
  private PantryWeekCloser pantryWeekCloser;
  private int priceStaleAfterDays = StorePriceFreshness.DEFAULT_STALE_AFTER_DAYS;

  private ShoppingListServiceTestBuilder(
      ShoppingListRepository listRepository,
      ShoppingProductRepository productRepository,
      CurrentUserProvider currentUserProvider) {
    this.listRepository = listRepository;
    this.productRepository = productRepository;
    this.currentUserProvider = currentUserProvider;
  }

  static ShoppingListServiceTestBuilder forUser(
      ShoppingListRepository listRepository,
      ShoppingProductRepository productRepository,
      UUID userId) {
    return new ShoppingListServiceTestBuilder(listRepository, productRepository, () -> userId);
  }

  static ShoppingListServiceTestBuilder forUser(
      ShoppingListRepository listRepository,
      ShoppingProductRepository productRepository,
      CurrentUserProvider currentUserProvider) {
    return new ShoppingListServiceTestBuilder(
        listRepository, productRepository, currentUserProvider);
  }

  ShoppingListServiceTestBuilder budgetService(ShoppingBudgetService budgetService) {
    this.budgetService = budgetService;
    return this;
  }

  ShoppingListServiceTestBuilder storeProducts(StoreProductRepository storeProductRepository) {
    this.storeProductRepository = storeProductRepository;
    return this;
  }

  ShoppingListServiceTestBuilder storeProducts(List<CatalogStoreProduct> storeProducts) {
    this.storeProductRepository = storeCatalogOf(storeProducts);
    return this;
  }

  ShoppingListServiceTestBuilder plannedWeek(PlannedWeekSource plannedWeek) {
    this.plannedWeek = plannedWeek;
    return this;
  }

  ShoppingListServiceTestBuilder foodLookup(FoodLookup foodLookup) {
    this.foodLookup = foodLookup;
    return this;
  }

  ShoppingListServiceTestBuilder clock(Clock clock) {
    this.clock = clock;
    return this;
  }

  ShoppingListServiceTestBuilder foodCatalog(FoodCatalogRepository foodCatalogRepository) {
    this.foodCatalogRepository = foodCatalogRepository;
    return this;
  }

  ShoppingListServiceTestBuilder foodCatalog(List<CatalogFood> foods) {
    this.foodCatalogRepository = foodCatalogOf(foods);
    return this;
  }

  ShoppingListServiceTestBuilder pantry(PantryRepository pantryRepository) {
    this.pantryRepository = pantryRepository;
    return this;
  }

  ShoppingListServiceTestBuilder pantryWeekCloser(PantryWeekCloser pantryWeekCloser) {
    this.pantryWeekCloser = pantryWeekCloser;
    return this;
  }

  ShoppingListServiceTestBuilder priceStaleAfterDays(int priceStaleAfterDays) {
    this.priceStaleAfterDays = priceStaleAfterDays;
    return this;
  }

  ShoppingListService build() {
    ShoppingBudgetService resolvedBudget =
        budgetService != null
            ? budgetService
            : new ShoppingBudgetService(productRepository, currentUserProvider);
    PantryWeekCloser resolvedCloser =
        pantryWeekCloser != null ? pantryWeekCloser : new PantryWeekCloser(pantryRepository, clock);
    return new ShoppingListService(
        listRepository,
        productRepository,
        resolvedBudget,
        currentUserProvider,
        storeProductRepository,
        plannedWeek,
        foodLookup,
        clock,
        foodCatalogRepository,
        pantryRepository,
        resolvedCloser,
        priceStaleAfterDays);
  }

  static ShoppingProductRepository ownerProductsOf(List<StoredShoppingProduct> owned) {
    return new ShoppingProductRepository() {
      @Override
      public List<StoredShoppingProduct> findAllByOwner(UUID userId) {
        return owned;
      }

      @Override
      public StoredShoppingProduct create(UUID userId, ShoppingProduct product) {
        throw new UnsupportedOperationException();
      }

      @Override
      public Optional<StoredShoppingProduct> update(
          UUID userId, String id, ShoppingProduct product) {
        throw new UnsupportedOperationException();
      }

      @Override
      public int addMissingCatalogReferences(UUID userId, List<String> storeProductIds) {
        return 0;
      }
    };
  }

  static StoreProductRepository storeCatalogOf(List<CatalogStoreProduct> catalog) {
    return new StoreProductRepository() {
      @Override
      public List<CatalogStoreProduct> findAll(String store) {
        return catalog;
      }

      @Override
      public Optional<CatalogStoreProduct> findById(String id) {
        return catalog.stream().filter(p -> p.id().equals(id)).findFirst();
      }

      @Override
      public void insert(CatalogStoreProduct product) {
        throw new UnsupportedOperationException();
      }

      @Override
      public void update(CatalogStoreProduct product) {
        throw new UnsupportedOperationException();
      }

      @Override
      public boolean delete(String id) {
        throw new UnsupportedOperationException();
      }
    };
  }

  static FoodCatalogRepository foodCatalogOf(List<CatalogFood> foods) {
    return new FoodCatalogRepository() {
      @Override
      public List<CatalogFood> findAll() {
        return foods;
      }

      @Override
      public Optional<CatalogFood> findById(String id) {
        return foods.stream().filter(food -> food.id().equals(id)).findFirst();
      }

      @Override
      public void insert(CatalogFood food) {
        throw new UnsupportedOperationException();
      }

      @Override
      public void update(CatalogFood food) {
        throw new UnsupportedOperationException();
      }

      @Override
      public boolean delete(String id) {
        throw new UnsupportedOperationException();
      }
    };
  }

  static PantryRepository emptyPantryRepository() {
    return new PantryRepository() {
      @Override
      public List<StoredPantryItem> findAllByOwner(UUID userId) {
        return List.of();
      }

      @Override
      public Optional<StoredPantryItem> findByOwnerAndFood(UUID userId, String foodId) {
        return Optional.empty();
      }

      @Override
      public StoredPantryItem upsert(UUID userId, PantryItem item, Instant updatedAt) {
        throw new UnsupportedOperationException();
      }

      @Override
      public boolean deleteByOwnerAndFood(UUID userId, String foodId) {
        return false;
      }
    };
  }

  static CatalogStoreProduct storeProduct(
      String id, String foodId, String amount, String unit, String price, boolean available) {
    return new CatalogStoreProduct(
        id,
        "MERCADONA",
        "Producto " + id,
        foodId,
        amount == null || unit == null ? null : amount + " " + unit,
        price == null ? null : new BigDecimal(price),
        null,
        ShoppingCategory.PROTEINAS,
        null,
        null,
        null,
        null,
        null,
        amount == null ? null : new BigDecimal(amount),
        unit,
        available,
        null,
        null);
  }

  static StoredShoppingProduct ownProduct(
      String id, String storeProductId, String foodId, String price) {
    return new StoredShoppingProduct(
        id,
        new ShoppingProduct(
            "Propio " + id,
            null,
            null,
            price == null ? null : new BigDecimal(price),
            null,
            foodId,
            null,
            null,
            ShoppingCategory.PROTEINAS,
            storeProductId));
  }

  static CatalogFood catalogFood(
      String id, String unitWeightGrams, Integer shelfLifeDays, boolean nonPerishable) {
    return new CatalogFood(
        id,
        id,
        new BigDecimal("100.0"),
        100,
        BigDecimal.TEN,
        BigDecimal.TEN,
        BigDecimal.ONE,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        unitWeightGrams == null ? null : new BigDecimal(unitWeightGrams),
        shelfLifeDays,
        nonPerishable);
  }

  static ResolvedDay resolvedDay(int dayNumber, ResolvedMeal... meals) {
    return new ResolvedDay(
        NutritionDayType.RUNNING,
        1,
        dayNumber,
        null,
        null,
        MacroTargets.none(),
        new NutritionTotals(0, 0, 0, 0),
        null,
        List.of(meals));
  }

  static ResolvedMeal resolvedMeal(
      MealType type, String name, String instructions, List<ResolvedItem> items) {
    return new ResolvedMeal(
        UUID.randomUUID(),
        type,
        name,
        null,
        false,
        instructions,
        MacroTargets.none(),
        new NutritionTotals(0, 0, 0, 0),
        items);
  }

  static ResolvedItem resolvedFoodItem(String foodId, double grams) {
    return new ResolvedItem(
        foodId, foodId, grams, new NutritionTotals(0, 0, 0, 0), false, null, null);
  }
}
