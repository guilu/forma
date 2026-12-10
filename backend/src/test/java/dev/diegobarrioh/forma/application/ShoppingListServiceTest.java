package dev.diegobarrioh.forma.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.diegobarrioh.forma.domain.MacroTargets;
import dev.diegobarrioh.forma.domain.MealType;
import dev.diegobarrioh.forma.domain.NutritionDayType;
import dev.diegobarrioh.forma.domain.NutritionTotals;
import dev.diegobarrioh.forma.domain.ShoppingCategory;
import dev.diegobarrioh.forma.domain.ShoppingListItem;
import dev.diegobarrioh.forma.domain.ShoppingListItemUse;
import dev.diegobarrioh.forma.domain.ShoppingListSource;
import dev.diegobarrioh.forma.domain.ShoppingListStatus;
import dev.diegobarrioh.forma.domain.ShoppingListUncoveredItem;
import dev.diegobarrioh.forma.domain.ShoppingListUncoveredReason;
import dev.diegobarrioh.forma.domain.ShoppingProduct;
import dev.diegobarrioh.forma.domain.ShoppingUnit;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link ShoppingListService} (FOR-39, FOR-108, FOR-109): resolves product names +
 * budget, threads {@code unit}/{@code servings}/{@code generatedAt} (FOR-108) and {@code
 * productUrl} (FOR-109), toggles checked state, regenerates the list and edits an item's quantity
 * (no Spring context — ADR-007).
 */
class ShoppingListServiceTest {

  private static final Instant GENERATED_AT = Instant.parse("2026-07-06T08:00:00Z");
  private static final UUID USER_ID = UUID.randomUUID();
  private static final UUID PLAN_A_ID = UUID.fromString("00000000-0000-4000-8000-0000000000a1");
  private static final UUID PLAN_B_ID = UUID.fromString("00000000-0000-4000-8000-0000000000a2");
  private static final PlannedWeekSource NO_ACTIVE_PLAN = (userId, date) -> Optional.empty();

  /**
   * The shared catalog a user's entries are created from. Two products is enough: the point is that
   * regenerate asks for every one of them, not how many there are.
   */
  private static final StoreProductRepository CATALOG =
      new StoreProductRepository() {
        @Override
        public List<CatalogStoreProduct> findAll(String store) {
          return List.of(catalogProduct("mercadona-oats"), catalogProduct("mercadona-rice"));
        }

        @Override
        public Optional<CatalogStoreProduct> findById(String id) {
          return Optional.empty();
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

  private static CatalogStoreProduct catalogProduct(String id) {
    return new CatalogStoreProduct(
        id,
        "MERCADONA",
        "Producto " + id,
        null,
        "1 kg",
        new BigDecimal("1.95"),
        null,
        ShoppingCategory.CEREALES_Y_LEGUMBRES,
        null,
        null,
        null,
        null,
        null,
        null,
        null,
        true,
        null,
        null);
  }

  private final FakeProductRepository products = new FakeProductRepository();
  private final FakeListRepository lists = new FakeListRepository();
  private final ShoppingListService service =
      new ShoppingListService(
          lists,
          products,
          new ShoppingBudgetService(products, () -> USER_ID),
          () -> USER_ID,
          CATALOG,
          NO_ACTIVE_PLAN);

  @Test
  void resolvesProductNamesAndComputesBudget() {
    ShoppingListView view = service.currentView();

    assertThat(view.status()).isEqualTo(ShoppingListStatus.ACTIVE);
    assertThat(view.generatedAt()).isEqualTo(GENERATED_AT);
    assertThat(view.items())
        .singleElement()
        .satisfies(
            entry -> {
              assertThat(entry.id()).isEqualTo("i1");
              assertThat(entry.productId()).isEqualTo("p1");
              assertThat(entry.productName()).isEqualTo("Avena");
              assertThat(entry.category()).isEqualTo(ShoppingCategory.CEREALES_Y_LEGUMBRES);
              assertThat(entry.quantity()).isEqualTo(2);
              assertThat(entry.unit()).isEqualTo(ShoppingUnit.KG);
              // p1 ("Avena") is not linked to a food item in this fixture -> no servings.
              assertThat(entry.servings()).isNull();
              assertThat(entry.productUrl()).isEqualTo("https://tienda.mercadona.es/p1");
            });
    // 1.95 * 2 = 3.90.
    assertThat(view.budget().weeklyEur()).isEqualByComparingTo("3.90");
  }

  @Test
  void resolvesServingsWhenProductIsLinkedToAFood() {
    FakeProductRepository linkedProducts = new FakeProductRepository("oats");
    FakeListRepository listsWithServings = new FakeListRepository(4);
    ShoppingListService serviceWithLinkedProduct =
        new ShoppingListService(
            listsWithServings,
            linkedProducts,
            new ShoppingBudgetService(linkedProducts, () -> USER_ID),
            () -> USER_ID,
            CATALOG,
            NO_ACTIVE_PLAN);

    ShoppingListView view = serviceWithLinkedProduct.currentView();

    assertThat(view.items())
        .singleElement()
        .satisfies(entry -> assertThat(entry.servings()).isEqualTo(4));
  }

  @Test
  void nonFoodLinkedItemHasNullServingsEvenIfStored() {
    // The product is not linked to a food (fixture default), so even a raw stored servings value
    // must not surface — never fabricate/leak servings for non-food items (spec edge case).
    FakeListRepository listsWithRawServings = new FakeListRepository(4);
    ShoppingListService serviceWithUnlinkedProduct =
        new ShoppingListService(
            listsWithRawServings,
            products,
            new ShoppingBudgetService(products, () -> USER_ID),
            () -> USER_ID,
            CATALOG,
            NO_ACTIVE_PLAN);

    ShoppingListView view = serviceWithUnlinkedProduct.currentView();

    assertThat(view.items())
        .singleElement()
        .satisfies(entry -> assertThat(entry.servings()).isNull());
  }

  @Test
  void unresolvedProductIdFallsBackToIdAsNameAndOtrosCategory() {
    ShoppingListService serviceWithNoProducts =
        new ShoppingListService(
            lists,
            new ShoppingProductRepository() {
              @Override
              public List<StoredShoppingProduct> findAllByOwner(UUID userId) {
                return List.of();
              }

              @Override
              public int addMissingCatalogReferences(UUID userId, List<String> storeProductIds) {
                return 0;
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
            },
            new ShoppingBudgetService(products, () -> USER_ID),
            () -> USER_ID,
            CATALOG,
            NO_ACTIVE_PLAN);

    ShoppingListView view = serviceWithNoProducts.currentView();

    assertThat(view.items())
        .singleElement()
        .satisfies(
            entry -> {
              assertThat(entry.productId()).isEqualTo("p1");
              assertThat(entry.productName()).isEqualTo("p1");
              assertThat(entry.category()).isEqualTo(ShoppingCategory.OTROS);
              assertThat(entry.servings()).isNull();
              // Unresolved product -> no URL to link out to either, not a broken link.
              assertThat(entry.productUrl()).isNull();
              // No product to derive a live cost from -> fall back to the last-known stored
              // snapshot instead of crashing or fabricating a cost from nothing.
              assertThat(entry.estimatedCostEur()).isEqualByComparingTo("3.90");
            });
  }

  @Test
  void productWithNoUrlSurfacesNullProductUrl() {
    FakeProductRepository productsWithoutUrl = new FakeProductRepository(null, false);
    ShoppingListService serviceWithoutUrl =
        new ShoppingListService(
            lists,
            productsWithoutUrl,
            new ShoppingBudgetService(productsWithoutUrl, () -> USER_ID),
            () -> USER_ID,
            CATALOG,
            NO_ACTIVE_PLAN);

    ShoppingListView view = serviceWithoutUrl.currentView();

    assertThat(view.items())
        .singleElement()
        .satisfies(entry -> assertThat(entry.productUrl()).isNull());
  }

  @Test
  void listLineCostReflectsCurrentProductPriceNotStaleStoredSnapshot() {
    // Stored snapshot cost (2.00) is stale — e.g. left over from before the product's price was
    // edited. The product's current price (fixture: 1.95) x quantity (2) = 3.90 must win, matching
    // what the budget total already derives (ShoppingBudgetCalculator) and what updateQuantity()
    // already recomputes. Regression test for the edit-price-stale-line bug.
    FakeListRepository listsWithStaleCost = new FakeListRepository(2, new BigDecimal("2.00"));
    ShoppingListService serviceWithStaleCost =
        new ShoppingListService(
            listsWithStaleCost,
            products,
            new ShoppingBudgetService(products, () -> USER_ID),
            () -> USER_ID,
            CATALOG,
            NO_ACTIVE_PLAN);

    ShoppingListView view = serviceWithStaleCost.currentView();

    assertThat(view.items())
        .singleElement()
        .satisfies(entry -> assertThat(entry.estimatedCostEur()).isEqualByComparingTo("3.90"));
  }

  @Test
  void listLineCostScalesWithQuantityGreaterThanOne() {
    // Stored cost (100.00) is intentionally wrong/irrelevant here — quantity 3 x current product
    // price 1.95 = 5.85 must be the live-derived value.
    FakeListRepository listsWithQuantityThree = new FakeListRepository(3, new BigDecimal("100.00"));
    ShoppingListService serviceWithQuantityThree =
        new ShoppingListService(
            listsWithQuantityThree,
            products,
            new ShoppingBudgetService(products, () -> USER_ID),
            () -> USER_ID,
            CATALOG,
            NO_ACTIVE_PLAN);

    ShoppingListView view = serviceWithQuantityThree.currentView();

    assertThat(view.items())
        .singleElement()
        .satisfies(entry -> assertThat(entry.estimatedCostEur()).isEqualByComparingTo("5.85"));
  }

  @Test
  void togglesCheckedState() {
    assertThat(service.setChecked("i1", true).item().checked()).isTrue();
  }

  @Test
  void unknownItemThrowsNotFound() {
    assertThatThrownBy(() -> service.setChecked("nope", true))
        .isInstanceOf(NotFoundException.class)
        .hasMessageContaining("nope");
  }

  @Test
  void regenerateRebuildsListFromProductCatalogAndResetsChecked() {
    ShoppingListView view = service.regenerate();

    assertThat(view.items())
        .singleElement()
        .satisfies(
            entry -> {
              assertThat(entry.productId()).isEqualTo("p1");
              assertThat(entry.quantity()).isEqualTo(1);
              // 1.95 * 1 = 1.95.
              assertThat(entry.estimatedCostEur()).isEqualByComparingTo("1.95");
              assertThat(entry.checked()).isFalse();
            });
    assertThat(lists.lastRegeneratedItems()).hasSize(1);
    assertThat(lists.lastRegeneratedAt()).isNotNull();
  }

  /**
   * A user's list is built from the shared catalog (FOR-192): regenerate first gives the account an
   * entry for every catalog product it does not have yet, then rebuilds the list from its entries.
   * Without that step a new account regenerates into an empty list forever, because it owns
   * nothing.
   */
  @Test
  void regenerateGivesTheAccountAnEntryForEveryCatalogProduct() {
    service.regenerate();

    assertThat(products.addedReferences())
        .containsExactlyInAnyOrder("mercadona-oats", "mercadona-rice");
  }

  @Test
  void regenerateOnEmptyProductCatalogProducesValidEmptyList() {
    ShoppingProductRepository noProducts =
        new ShoppingProductRepository() {
          @Override
          public List<StoredShoppingProduct> findAllByOwner(UUID userId) {
            return List.of();
          }

          @Override
          public int addMissingCatalogReferences(UUID userId, List<String> storeProductIds) {
            return 0;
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
        };
    ShoppingListService serviceWithNoProducts =
        new ShoppingListService(
            lists,
            noProducts,
            new ShoppingBudgetService(noProducts, () -> USER_ID),
            () -> USER_ID,
            CATALOG,
            NO_ACTIVE_PLAN);

    ShoppingListView view = serviceWithNoProducts.regenerate();

    assertThat(view.items()).isEmpty();
  }

  @Test
  void regenerateCreatesTheFirstListWhenTheAccountHasNone() {
    FakeListRepository listsWithNoActive = new FakeListRepository();
    listsWithNoActive.hasActiveList = false;
    ShoppingListService serviceWithNoActiveList =
        new ShoppingListService(
            listsWithNoActive,
            products,
            new ShoppingBudgetService(products, () -> USER_ID),
            () -> USER_ID,
            CATALOG,
            NO_ACTIVE_PLAN);

    assertThat(serviceWithNoActiveList.regenerate().items()).isNotEmpty();
  }

  /**
   * Una cuenta sin lista no es un fallo, y decirlo importa: el 404 hacía que la pantalla enseñara
   * «no se pudo cargar», que acusa de una avería donde solo falta pulsar un botón.
   */
  @Test
  void currentViewOfAnAccountWithNoListIsAnEmptyWeek() {
    FakeListRepository listsWithNoActive = new FakeListRepository();
    listsWithNoActive.hasActiveList = false;
    ShoppingListService serviceWithNoActiveList =
        new ShoppingListService(
            listsWithNoActive,
            products,
            new ShoppingBudgetService(products, () -> USER_ID),
            () -> USER_ID,
            CATALOG,
            NO_ACTIVE_PLAN);

    ShoppingListView view = serviceWithNoActiveList.currentView();

    assertThat(view.items()).isEmpty();
    assertThat(view.weekStartDate().getDayOfWeek()).isEqualTo(java.time.DayOfWeek.MONDAY);
  }

  @Test
  void quantityEditRecalculatesCostFromProductPrice() {
    StoredShoppingListItem updated = service.updateQuantity("i1", 5);

    // 1.95 * 5 = 9.75.
    assertThat(updated.item().quantity()).isEqualTo(5);
    assertThat(updated.item().estimatedCostEur()).isEqualByComparingTo("9.75");
  }

  @Test
  void quantityEditToSameValueIsIdempotent() {
    StoredShoppingListItem updated = service.updateQuantity("i1", 2);

    assertThat(updated.item().quantity()).isEqualTo(2);
    assertThat(updated.item().estimatedCostEur()).isEqualByComparingTo("3.90");
  }

  @Test
  void quantityEditOnUnknownItemThrowsNotFound() {
    assertThatThrownBy(() -> service.updateQuantity("nope", 3))
        .isInstanceOf(NotFoundException.class)
        .hasMessageContaining("nope");
  }

  @Test
  void quantityEditOnUnresolvableProductThrowsNotFoundInsteadOfFabricatingCost() {
    FakeListRepository listsWithOrphanItem = new FakeListRepository();
    listsWithOrphanItem.orphanProductId = true;
    ShoppingListService serviceWithOrphanItem =
        new ShoppingListService(
            listsWithOrphanItem,
            products,
            new ShoppingBudgetService(products, () -> USER_ID),
            () -> USER_ID,
            CATALOG,
            NO_ACTIVE_PLAN);

    assertThatThrownBy(() -> serviceWithOrphanItem.updateQuantity("i1", 3))
        .isInstanceOf(NotFoundException.class);
  }

  private static final class FakeListRepository implements ShoppingListRepository {
    private boolean hasActiveList = true;
    private boolean orphanProductId = false;
    private List<ShoppingListItem> lastRegeneratedItems;
    private Instant lastRegeneratedAt;
    private LocalDate weekStartDate = LocalDate.of(2026, 7, 6);
    private Instant generatedAt = GENERATED_AT;
    private ShoppingListSource source = ShoppingListSource.CATALOG;
    private UUID sourcePlanId = null;
    private List<ShoppingListUncoveredItem> uncovered = List.of();

    // Mutable "persisted" items, keyed by id, so regenerate/updateQuantity/setChecked/findItem all
    // behave like a real store (subsequent findActive()/findItem() reflect prior writes), mirroring
    // JdbcShoppingListRepository's real persistence semantics.
    private final java.util.LinkedHashMap<String, ShoppingListItem> itemsById =
        new java.util.LinkedHashMap<>();

    FakeListRepository() {
      this(null);
    }

    FakeListRepository(Integer storedServings) {
      itemsById.put(
          "i1",
          new ShoppingListItem(
              "p1", 2, new BigDecimal("3.90"), false, ShoppingUnit.KG, storedServings));
    }

    // Lets tests seed a stored snapshot cost that intentionally diverges from the fixture
    // product's current price x quantity, to prove the live view no longer trusts it.
    FakeListRepository(int quantity, BigDecimal storedCost) {
      itemsById.put(
          "i1", new ShoppingListItem("p1", quantity, storedCost, false, ShoppingUnit.KG, null));
    }

    List<ShoppingListItem> lastRegeneratedItems() {
      return lastRegeneratedItems;
    }

    Instant lastRegeneratedAt() {
      return lastRegeneratedAt;
    }

    @Override
    public Optional<ActiveShoppingList> findActive(UUID userId) {
      if (!hasActiveList) {
        return Optional.empty();
      }
      List<StoredShoppingListItem> items =
          itemsById.entrySet().stream()
              .map(e -> new StoredShoppingListItem(e.getKey(), e.getValue()))
              .toList();
      return Optional.of(
          new ActiveShoppingList(
              "list1",
              weekStartDate,
              ShoppingListStatus.ACTIVE,
              null,
              items,
              generatedAt,
              source,
              sourcePlanId,
              uncovered));
    }

    @Override
    public Optional<StoredShoppingListItem> setChecked(
        UUID userId, String itemId, boolean checked) {
      ShoppingListItem item = itemsById.get(itemId);
      if (item == null) {
        return Optional.empty();
      }
      ShoppingListItem updated =
          new ShoppingListItem(
              item.productId(),
              item.quantity(),
              item.estimatedCostEur(),
              checked,
              item.unit(),
              item.servings(),
              item.uses());
      itemsById.put(itemId, updated);
      return Optional.of(new StoredShoppingListItem(itemId, updated));
    }

    @Override
    public Optional<ActiveShoppingList> regenerate(
        UUID userId,
        List<ShoppingListItem> items,
        LocalDate newWeekStartDate,
        Instant newGeneratedAt,
        ShoppingListSource newSource,
        UUID newSourcePlanId,
        List<ShoppingListUncoveredItem> newUncovered) {
      // Regenerar CREA la lista cuando no hay ninguna, igual que el adaptador JDBC: era la única
      // puerta a la primera lista y estaba cerrada por dentro.
      this.hasActiveList = true;
      this.lastRegeneratedItems = new ArrayList<>(items);
      this.lastRegeneratedAt = newGeneratedAt;
      itemsById.clear();
      for (int i = 0; i < items.size(); i++) {
        itemsById.put("regen-" + i, items.get(i));
      }
      this.weekStartDate = newWeekStartDate;
      this.generatedAt = newGeneratedAt;
      this.source = newSource;
      this.sourcePlanId = newSourcePlanId;
      this.uncovered = newUncovered == null ? List.of() : List.copyOf(newUncovered);
      return findActive(userId);
    }

    @Override
    public Optional<StoredShoppingListItem> updateQuantity(
        UUID userId, String itemId, int quantity, BigDecimal estimatedCostEur) {
      ShoppingListItem item = itemsById.get(itemId);
      if (item == null) {
        return Optional.empty();
      }
      ShoppingListItem updated =
          new ShoppingListItem(
              item.productId(),
              quantity,
              estimatedCostEur,
              item.checked(),
              item.unit(),
              item.servings(),
              item.uses());
      itemsById.put(itemId, updated);
      return Optional.of(new StoredShoppingListItem(itemId, updated));
    }

    @Override
    public Optional<StoredShoppingListItem> findItem(UUID userId, String itemId) {
      ShoppingListItem item = itemsById.get(itemId);
      if (item == null) {
        return Optional.empty();
      }
      if (orphanProductId) {
        item =
            new ShoppingListItem(
                "unknown-product",
                item.quantity(),
                item.estimatedCostEur(),
                item.checked(),
                item.unit(),
                item.servings(),
                item.uses());
      }
      return Optional.of(new StoredShoppingListItem(itemId, item));
    }

    @Override
    public boolean deleteItem(UUID userId, String itemId) {
      return itemsById.remove(itemId) != null;
    }
  }

  private static final class FakeProductRepository implements ShoppingProductRepository {
    private final List<String> addedReferences = new ArrayList<>();
    private final String linkedFoodItemId;
    private final boolean withUrl;
    private final BigDecimal price;
    private final String storeProductId;

    FakeProductRepository() {
      this(null, true, new BigDecimal("1.95"), null);
    }

    FakeProductRepository(String linkedFoodItemId) {
      this(linkedFoodItemId, true, new BigDecimal("1.95"), null);
    }

    FakeProductRepository(String linkedFoodItemId, boolean withUrl) {
      this(linkedFoodItemId, withUrl, new BigDecimal("1.95"), null);
    }

    FakeProductRepository(
        String linkedFoodItemId, boolean withUrl, BigDecimal price, String storeProductId) {
      this.linkedFoodItemId = linkedFoodItemId;
      this.withUrl = withUrl;
      this.price = price;
      this.storeProductId = storeProductId;
    }

    @Override
    public List<StoredShoppingProduct> findAllByOwner(UUID userId) {
      return List.of(
          new StoredShoppingProduct(
              "p1",
              new ShoppingProduct(
                  "Avena",
                  withUrl ? "https://tienda.mercadona.es/p1" : null,
                  null,
                  price,
                  null,
                  linkedFoodItemId,
                  null,
                  null,
                  ShoppingCategory.CEREALES_Y_LEGUMBRES,
                  storeProductId)));
    }

    @Override
    public StoredShoppingProduct create(UUID userId, ShoppingProduct product) {
      throw new UnsupportedOperationException();
    }

    @Override
    public Optional<StoredShoppingProduct> update(UUID userId, String id, ShoppingProduct product) {
      throw new UnsupportedOperationException();
    }

    @Override
    public int addMissingCatalogReferences(UUID userId, List<String> storeProductIds) {
      addedReferences.addAll(storeProductIds);
      return storeProductIds.size();
    }

    List<String> addedReferences() {
      return addedReferences;
    }
  }

  private record SingleProductCatalog(CatalogStoreProduct product)
      implements StoreProductRepository {
    @Override
    public List<CatalogStoreProduct> findAll(String store) {
      return List.of(product);
    }

    @Override
    public Optional<CatalogStoreProduct> findById(String id) {
      return product.id().equals(id) ? Optional.of(product) : Optional.empty();
    }

    @Override
    public void insert(CatalogStoreProduct ignored) {
      throw new UnsupportedOperationException();
    }

    @Override
    public void update(CatalogStoreProduct ignored) {
      throw new UnsupportedOperationException();
    }

    @Override
    public boolean delete(String id) {
      throw new UnsupportedOperationException();
    }
  }

  /** Un producto del catálogo que cubre un alimento, con nombre y envase configurables. */
  private static CatalogStoreProduct catalogProductFor(
      String id,
      String name,
      String foodId,
      String packageAmount,
      String packageUnit,
      String price) {
    return new CatalogStoreProduct(
        id,
        "MERCADONA",
        name,
        foodId,
        packageAmount == null || packageUnit == null ? null : packageAmount + " " + packageUnit,
        price == null ? null : new BigDecimal(price),
        null,
        ShoppingCategory.CEREALES_Y_LEGUMBRES,
        null,
        null,
        null,
        null,
        null,
        packageAmount == null ? null : new BigDecimal(packageAmount),
        packageUnit,
        true,
        null,
        null);
  }

  /** Un producto del catálogo que cubre un alimento, con el envase que declara la tienda. */
  private static CatalogStoreProduct catalogProductFor(
      String id, String foodId, String packageAmount, String packageUnit, String price) {
    return catalogProductFor(id, "Producto " + id, foodId, packageAmount, packageUnit, price);
  }

  private static ResolvedDay dayEating(String foodId, double grams) {
    ResolvedMeal meal =
        new ResolvedMeal(
            UUID.randomUUID(),
            MealType.BREAKFAST,
            "Desayuno",
            null,
            false,
            null,
            MacroTargets.none(),
            new NutritionTotals(0, 0, 0, 0),
            List.of(
                new ResolvedItem(
                    foodId,
                    "Alimento",
                    grams,
                    new NutritionTotals(0, 0, 0, 0),
                    false,
                    null,
                    null)));
    return new ResolvedDay(
        NutritionDayType.RUNNING,
        1,
        1,
        null,
        null,
        MacroTargets.none(),
        new NutritionTotals(0, 0, 0, 0),
        null,
        List.of(meal));
  }

  private ShoppingListService serviceFollowing(
      List<ResolvedDay> planDays, List<CatalogStoreProduct> catalog) {
    return new ShoppingListService(
        lists,
        products,
        new ShoppingBudgetService(products, () -> USER_ID),
        () -> USER_ID,
        catalogOf(catalog),
        planDays.isEmpty()
            ? NO_ACTIVE_PLAN
            : new FakePlannedWeekSource(
                new PlannedWeekSource.PlanInfo(PLAN_A_ID, "Plan activo", GENERATED_AT), planDays));
  }

  /**
   * La semana se suma entera y se pide en envases enteros.
   *
   * <p>80 g de avena en siete días son 560, y en bolsas de 500 g eso son dos bolsas: quedarse en
   * una dejaría la semana corta el último día.
   */
  @Test
  void asksForThePackagesThatCoverTheWeek() {
    List<ResolvedDay> week =
        List.of(
            dayEating("oats", 80),
            dayEating("oats", 80),
            dayEating("oats", 80),
            dayEating("oats", 80),
            dayEating("oats", 80),
            dayEating("oats", 80),
            dayEating("oats", 80));
    ShoppingListService service =
        serviceFollowing(
            week, List.of(catalogProductFor("mercadona-oats", "oats", "500", "G", "1.55")));

    ShoppingListView view = service.regenerate();

    assertThat(view.items())
        .singleElement()
        .satisfies(item -> assertThat(item.quantity()).isEqualTo(2));
  }

  /**
   * Lo que el plan pide y la tienda no tiene catalogado entra igualmente, y entra SIN precio.
   *
   * <p>Cero diría que sale gratis y arrastraría el presupuesto hacia abajo; nulo dice que nadie lo
   * ha dicho, que es la verdad y además es la señal de qué falta por catalogar.
   */
  @Test
  void listsWhatIsMissingFromTheCatalogWithoutAPrice() {
    ShoppingListService service = serviceFollowing(List.of(dayEating("quinoa", 300)), List.of());

    ShoppingListView view = service.regenerate();

    assertThat(view.items())
        .singleElement()
        .satisfies(
            item -> {
              assertThat(item.productId()).isEqualTo("quinoa");
              assertThat(item.estimatedCostEur()).isNull();
            });
  }

  @Test
  void keepsACataloguedProductWithUnknownPriceReadableAndBudgetable() {
    FakeProductRepository unpricedProducts =
        new FakeProductRepository("oats", true, null, "mercadona-oats");
    ShoppingListService service =
        new ShoppingListService(
            lists,
            unpricedProducts,
            new ShoppingBudgetService(unpricedProducts, () -> USER_ID),
            () -> USER_ID,
            new SingleProductCatalog(catalogProductFor("mercadona-oats", "oats", "500", "G", null)),
            new FakePlannedWeekSource(
                new PlannedWeekSource.PlanInfo(PLAN_A_ID, "Plan activo", GENERATED_AT),
                List.of(dayEating("oats", 400))));

    ShoppingListView view = service.regenerate();

    assertThat(view.items())
        .singleElement()
        .satisfies(
            item -> {
              assertThat(item.catalogued()).isTrue();
              assertThat(item.estimatedCostEur()).isNull();
            });
    assertThat(view.budget().weeklyEur()).isEqualByComparingTo("0.00");
  }

  /** Sin plan activo la lista sigue saliendo del catálogo, como antes de todo esto. */
  @Test
  void fallsBackToTheCatalogWhenNoPlanIsBeingFollowed() {
    ShoppingListService service = serviceFollowing(List.of(), List.of(catalogProduct("x")));

    assertThat(service.regenerate().items()).isNotEmpty();
  }

  @Test
  void expandsRecipeIngredientsIntoShoppingListPackages() {
    ResolvedMeal dishMeal =
        new ResolvedMeal(
            UUID.randomUUID(),
            MealType.LUNCH,
            "Guiso de arroz",
            null,
            false,
            null,
            MacroTargets.none(),
            new NutritionTotals(0, 0, 0, 0),
            List.of(
                new ResolvedItem(
                    null,
                    "Guiso de arroz",
                    300,
                    new NutritionTotals(0, 0, 0, 0),
                    false,
                    null,
                    null,
                    List.of(
                        new ResolvedItem.IngredientNeed("rice", 600),
                        new ResolvedItem.IngredientNeed("chicken", 1200)))));
    ResolvedDay day =
        new ResolvedDay(
            NutritionDayType.RUNNING,
            1,
            1,
            null,
            null,
            MacroTargets.none(),
            new NutritionTotals(0, 0, 0, 0),
            null,
            List.of(dishMeal));

    ShoppingListService service =
        serviceFollowing(
            List.of(day),
            List.of(
                catalogProductFor("mercadona-rice", "rice", "1", "KG", "1.20"),
                catalogProductFor("mercadona-chicken", "chicken", "0.5", "KG", "3.33")));

    ShoppingListView view = service.regenerate();

    assertThat(view.items()).hasSize(2);
    assertThat(view.items().get(0).quantity()).isEqualTo(1);
    assertThat(view.items().get(1).quantity()).isEqualTo(3);
  }

  @Test
  void resolvesUncataloguedFoodNameFromFoodCatalog() {
    ShoppingListService service =
        new ShoppingListService(
            lists,
            products,
            new ShoppingBudgetService(products, () -> USER_ID),
            () -> USER_ID,
            new SingleProductCatalog(
                catalogProductFor("mercadona-oats", "oats", "0.8", "KG", "1.30")),
            new FakePlannedWeekSource(
                new PlannedWeekSource.PlanInfo(PLAN_A_ID, "Plan activo", GENERATED_AT),
                List.of(dayEating("lentils", 200))),
            foodId ->
                "lentils".equals(foodId)
                    ? Optional.of(
                        new dev.diegobarrioh.forma.domain.FoodItem(
                            "lentils", "Lentejas", 350, 24.0, 60.0, 1.5, 100))
                    : Optional.empty());

    ShoppingListView view = service.regenerate();

    assertThat(view.items())
        .singleElement()
        .satisfies(
            item -> {
              assertThat(item.productId()).isEqualTo("lentils");
              assertThat(item.productName()).isEqualTo("Lentejas");
              assertThat(item.estimatedCostEur()).isNull();
            });
  }

  /**
   * Con dos productos para el mismo alimento y uno sin cantidad declarada, gana siempre el que
   * declara un envase convertible a gramos, sin importar el orden devuelto por el repositorio.
   *
   * <p>Caso banana: 360 g con envases de 0.170 kg son siempre 3 envases, nunca 1.
   */
  @Test
  void prefersProductWithConvertiblePackageOverUnquantifiedDuplicateRegardlessOfOrder() {
    CatalogStoreProduct withoutAmount =
        catalogProductFor("mercadona-3819", "Plátanos", "banana", null, null, "0.36");
    CatalogStoreProduct withWeight =
        catalogProductFor("mercadona-banana", "Plátanos", "banana", "0.170", "KG", "0.36");
    List<ResolvedDay> week = List.of(dayEating("banana", 360));

    ShoppingListView unquantifiedFirst =
        serviceFollowing(week, List.of(withoutAmount, withWeight)).regenerate();
    ShoppingListView quantifiedFirst =
        serviceFollowing(week, List.of(withWeight, withoutAmount)).regenerate();

    for (ShoppingListView view : List.of(unquantifiedFirst, quantifiedFirst)) {
      assertThat(view.items())
          .singleElement()
          .satisfies(
              item -> {
                assertThat(item.productId()).isEqualTo("mercadona-banana");
                assertThat(item.quantity()).isEqualTo(3);
              });
    }
  }

  /**
   * Un producto con envase convertible gana también frente a otro que ordena antes por nombre pero
   * no declara peso (caso almonds-walnuts).
   */
  @Test
  void prefersConvertiblePackageOverAlphabeticallyEarlierProductWithoutAmount() {
    CatalogStoreProduct unquantifiedEarlierName =
        catalogProductFor(
            "mercadona-almendra",
            "Almendra natural Hacendado",
            "almonds-walnuts",
            null,
            null,
            "2.90");
    CatalogStoreProduct quantifiedLaterName =
        catalogProductFor(
            "mercadona-almonds-walnuts",
            "Cocktail frutos secos",
            "almonds-walnuts",
            "200",
            "G",
            "2.50");
    List<ResolvedDay> week = List.of(dayEating("almonds-walnuts", 350));

    ShoppingListView view =
        serviceFollowing(week, List.of(unquantifiedEarlierName, quantifiedLaterName)).regenerate();

    assertThat(view.items())
        .singleElement()
        .satisfies(
            item -> {
              assertThat(item.productId()).isEqualTo("mercadona-almonds-walnuts");
              assertThat(item.quantity()).isEqualTo(2);
            });
  }

  /**
   * Si varios productos disponibles tienen envase convertible para el mismo alimento, el desempate
   * por {@code id} garantiza el mismo resultado en cualquier orden y al regenerar dos veces.
   */
  @Test
  void breaksTiesDeterministicallyByIdAndRepeatsIdenticalResult() {
    CatalogStoreProduct higherId =
        catalogProductFor("mercadona-banana-z", "Plátanos", "banana", "0.500", "KG", "1.10");
    CatalogStoreProduct lowerId =
        catalogProductFor("mercadona-banana-a", "Plátanos", "banana", "0.170", "KG", "0.36");
    List<ResolvedDay> week = List.of(dayEating("banana", 360));

    ShoppingListService svcReverseOrder = serviceFollowing(week, List.of(higherId, lowerId));
    ShoppingListView firstRun = svcReverseOrder.regenerate();
    ShoppingListView secondRun = svcReverseOrder.regenerate();
    ShoppingListView forwardOrderRun =
        serviceFollowing(week, List.of(lowerId, higherId)).regenerate();

    for (ShoppingListView view : List.of(firstRun, secondRun, forwardOrderRun)) {
      assertThat(view.items())
          .singleElement()
          .satisfies(
              item -> {
                assertThat(item.productId()).isEqualTo("mercadona-banana-a");
                assertThat(item.quantity()).isEqualTo(3);
                assertThat(item.estimatedCostEur()).isEqualByComparingTo("1.08");
              });
    }
  }

  /**
   * Criterio #319: con dos productos calculables para el mismo alimento, se elige el que abarata lo
   * que pide el plan, incluso si el otro tiene menor id o menor €/kg.
   */
  @Test
  void choosesCheaperTotalPurchaseCostEvenWhenMoreExpensiveProductHasLowerId() {
    CatalogStoreProduct bulk =
        catalogProductFor(
            "mercadona-a-bulk", "Almendra 1 kg", "almonds-walnuts", "1", "KG", "9.00");
    CatalogStoreProduct small =
        catalogProductFor(
            "mercadona-z-small", "Almendra 200 g", "almonds-walnuts", "200", "G", "2.30");

    assertPlanChoice(
        List.of(dayEating("almonds-walnuts", 100)),
        List.of(bulk, small),
        "mercadona-z-small",
        1,
        "2.30");
    assertPlanChoice(
        List.of(dayEating("almonds-walnuts", 900)),
        List.of(bulk, small),
        "mercadona-a-bulk",
        1,
        "9.00");
  }

  /** Criterio #319: un producto sin precio pierde frente a uno con precio aunque tenga menor id. */
  @Test
  void prefersPricedCatalogProductOverUnpricedEvenWithHigherId() {
    CatalogStoreProduct unpriced =
        catalogProductFor("mercadona-a-unpriced", "Almendra", "almonds-walnuts", "200", "G", null);
    CatalogStoreProduct priced =
        catalogProductFor("mercadona-z-priced", "Almendra", "almonds-walnuts", "200", "G", "2.60");

    assertPlanChoice(
        List.of(dayEating("almonds-walnuts", 150)),
        List.of(unpriced, priced),
        "mercadona-z-priced",
        1,
        "2.60");
  }

  /**
   * Criterio #319: con coste total y precio por kilo empatados, la elección sigue siendo estable
   * entre regeneraciones independientemente del orden del catálogo.
   */
  @Test
  void breaksCompleteTiesDeterministicallyByIdAcrossRegenerations() {
    CatalogStoreProduct first =
        catalogProductFor("mercadona-3819", "Plátano", "banana", "0.170", "KG", "0.39");
    CatalogStoreProduct second =
        catalogProductFor("mercadona-banana", "Plátano", "banana", "0.170", "KG", "0.39");
    List<ResolvedDay> week = List.of(dayEating("banana", 360));

    ShoppingListService svc = serviceFollowing(week, List.of(second, first));
    ShoppingListView run1 = svc.regenerate();
    ShoppingListView run2 = svc.regenerate();
    ShoppingListView forward = serviceFollowing(week, List.of(first, second)).regenerate();

    for (ShoppingListView view : List.of(run1, run2, forward)) {
      assertThat(view.items())
          .singleElement()
          .satisfies(
              item -> {
                assertThat(item.productId()).isEqualTo("mercadona-3819");
                assertThat(item.quantity()).isEqualTo(3);
                assertThat(item.estimatedCostEur()).isEqualByComparingTo("1.17");
              });
    }
  }

  /**
   * Los {@code shopping_products} del usuario con {@code store_product_id} siguen mandando: si el
   * usuario sobrescribió el precio de uno de los candidatos, se elige con ese precio efectivo y se
   * conserva el id de su producto.
   */
  @Test
  void respectsUserOverriddenProductPriceWhenChoosingCheapestCandidate() {
    CatalogStoreProduct cheaperInCatalog =
        catalogProductFor("mercadona-a", "Almendra A", "almonds-walnuts", "200", "G", "2.30");
    CatalogStoreProduct overriddenByUser =
        catalogProductFor("mercadona-b", "Almendra B", "almonds-walnuts", "200", "G", "2.60");

    ShoppingProductRepository userProducts =
        ownerProductsOf(
            List.of(
                ownCatalogProduct("own-a", "mercadona-a", "almonds-walnuts", "2.30"),
                ownCatalogProduct("own-b", "mercadona-b", "almonds-walnuts", "1.80")));

    ShoppingListService svc =
        new ShoppingListService(
            new FakeListRepository(),
            userProducts,
            new ShoppingBudgetService(userProducts, () -> USER_ID),
            () -> USER_ID,
            catalogOf(List.of(cheaperInCatalog, overriddenByUser)),
            new FakePlannedWeekSource(
                new PlannedWeekSource.PlanInfo(PLAN_A_ID, "Plan activo", GENERATED_AT),
                List.of(dayEating("almonds-walnuts", 150))));

    ShoppingListView view = svc.regenerate();

    assertThat(view.items())
        .singleElement()
        .satisfies(
            item -> {
              assertThat(item.productId()).isEqualTo("own-b");
              assertThat(item.quantity()).isEqualTo(1);
              assertThat(item.estimatedCostEur()).isEqualByComparingTo("1.80");
            });
  }

  private void assertPlanChoice(
      List<ResolvedDay> week,
      List<CatalogStoreProduct> catalog,
      String expectedProductId,
      int expectedQuantity,
      String expectedCostEur) {
    for (List<CatalogStoreProduct> order : List.of(catalog, catalog.reversed())) {
      ShoppingListView view = serviceFollowing(week, order).regenerate();
      assertThat(view.items())
          .singleElement()
          .satisfies(
              item -> {
                assertThat(item.productId()).isEqualTo(expectedProductId);
                assertThat(item.quantity()).isEqualTo(expectedQuantity);
                assertThat(item.estimatedCostEur()).isEqualByComparingTo(expectedCostEur);
              });
    }
  }

  private static StoredShoppingProduct ownCatalogProduct(
      String id, String storeProductId, String foodId, String price) {
    return new StoredShoppingProduct(
        id,
        new ShoppingProduct(
            "Producto " + id,
            null,
            "200 G",
            new BigDecimal(price),
            null,
            foodId,
            null,
            null,
            ShoppingCategory.GRASAS_Y_ACEITES,
            storeProductId));
  }

  private static ShoppingProductRepository ownerProductsOf(List<StoredShoppingProduct> owned) {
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

  private static StoreProductRepository catalogOf(List<CatalogStoreProduct> catalog) {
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
        throw new UnsupportedOperationException("not used by this test");
      }

      @Override
      public void update(CatalogStoreProduct product) {
        throw new UnsupportedOperationException("not used by this test");
      }

      @Override
      public boolean delete(String id) {
        throw new UnsupportedOperationException("not used by this test");
      }
    };
  }

  @Test
  void regenerateFromActivePlanRecordsPlanSourceAndIsNotStale() {
    MutableClock clock = new MutableClock(Instant.parse("2026-12-08T10:00:00Z"), ZoneOffset.UTC);
    FakePlannedWeekSource planSource =
        new FakePlannedWeekSource(
            new PlannedWeekSource.PlanInfo(
                PLAN_A_ID, "Recomposición 12 semanas", Instant.parse("2026-12-07T09:00:00Z")),
            List.of(dayEating("oats", 400)));
    ShoppingListService svc =
        new ShoppingListService(
            lists,
            products,
            new ShoppingBudgetService(products, () -> USER_ID),
            () -> USER_ID,
            new SingleProductCatalog(
                catalogProductFor("mercadona-oats", "oats", "500", "G", "1.55")),
            planSource,
            foodId -> Optional.empty(),
            clock);

    ShoppingListView view = svc.regenerate();

    assertThat(view.source()).isEqualTo(ShoppingListSource.PLAN);
    assertThat(view.sourcePlanId()).isEqualTo(PLAN_A_ID);
    assertThat(view.sourcePlanName()).isEqualTo("Recomposición 12 semanas");
    assertThat(view.stale()).isFalse();
  }

  @Test
  void modifyingActivePlanAfterGenerationMarksListStaleUntilRegenerated() {
    MutableClock clock = new MutableClock(Instant.parse("2026-12-08T10:00:00Z"), ZoneOffset.UTC);
    FakePlannedWeekSource planSource =
        new FakePlannedWeekSource(
            new PlannedWeekSource.PlanInfo(
                PLAN_A_ID, "Recomposición 12 semanas", Instant.parse("2026-12-07T09:00:00Z")),
            List.of(dayEating("oats", 400)));
    ShoppingListService svc =
        new ShoppingListService(
            lists,
            products,
            new ShoppingBudgetService(products, () -> USER_ID),
            () -> USER_ID,
            new SingleProductCatalog(
                catalogProductFor("mercadona-oats", "oats", "500", "G", "1.55")),
            planSource,
            foodId -> Optional.empty(),
            clock);

    svc.regenerate();
    assertThat(svc.currentView().stale()).isFalse();

    // El plan se edita o escala después de generar la lista.
    planSource.setActivePlan(
        new PlannedWeekSource.PlanInfo(
            PLAN_A_ID, "Recomposición 12 semanas", Instant.parse("2026-12-08T10:05:00Z")),
        List.of(dayEating("oats", 600)));

    ShoppingListView staleView = svc.currentView();
    assertThat(staleView.stale()).isTrue();
    assertThat(staleView.source()).isEqualTo(ShoppingListSource.PLAN);
    assertThat(staleView.sourcePlanName()).isEqualTo("Recomposición 12 semanas");

    // Regenerar a las 10:10 quita el aviso.
    clock.setInstant(Instant.parse("2026-12-08T10:10:00Z"));
    ShoppingListView freshView = svc.regenerate();
    assertThat(freshView.stale()).isFalse();
  }

  @Test
  void planListFromAnEarlierWeekIsStaleEvenIfThePlanWasNotTouched() {
    // Martes 8 de diciembre: lunes de esa semana, el 7.
    MutableClock clock = new MutableClock(Instant.parse("2026-12-08T10:00:00Z"), ZoneOffset.UTC);
    FakePlannedWeekSource planSource =
        new FakePlannedWeekSource(
            new PlannedWeekSource.PlanInfo(
                PLAN_A_ID, "Recomposición 12 semanas", Instant.parse("2026-12-07T09:00:00Z")),
            List.of(dayEating("oats", 400)));
    ShoppingListService svc =
        new ShoppingListService(
            lists,
            products,
            new ShoppingBudgetService(products, () -> USER_ID),
            () -> USER_ID,
            new SingleProductCatalog(
                catalogProductFor("mercadona-oats", "oats", "500", "G", "1.55")),
            planSource,
            foodId -> Optional.empty(),
            clock);

    svc.regenerate();

    // Domingo 13 por la noche: sigue siendo la misma semana.
    clock.setInstant(Instant.parse("2026-12-13T23:30:00Z"));
    assertThat(svc.currentView().stale()).isFalse();

    // Lunes 14: semana nueva, el plan no se ha tocado y aun así la lista ya no vale.
    clock.setInstant(Instant.parse("2026-12-14T00:30:00Z"));
    assertThat(svc.currentView().stale()).isTrue();

    ShoppingListView regenerated = svc.regenerate();
    assertThat(regenerated.weekStartDate()).isEqualTo(LocalDate.of(2026, 12, 14));
    assertThat(regenerated.stale()).isFalse();
  }

  @Test
  void activatingAnotherPlanMarksListStaleWhileKeepingOriginalPlanName() {
    MutableClock clock = new MutableClock(Instant.parse("2026-12-08T10:00:00Z"), ZoneOffset.UTC);
    FakePlannedWeekSource planSource =
        new FakePlannedWeekSource(
            new PlannedWeekSource.PlanInfo(
                PLAN_A_ID, "Plan otoño", Instant.parse("2026-12-07T09:00:00Z")),
            List.of(dayEating("oats", 400)));
    ShoppingListService svc =
        new ShoppingListService(
            lists,
            products,
            new ShoppingBudgetService(products, () -> USER_ID),
            () -> USER_ID,
            new SingleProductCatalog(
                catalogProductFor("mercadona-oats", "oats", "500", "G", "1.55")),
            planSource,
            foodId -> Optional.empty(),
            clock);

    svc.regenerate();

    // Se activa otro plan distinto: el subtítulo sigue diciendo de qué plan salió la lista.
    planSource.setActivePlan(
        new PlannedWeekSource.PlanInfo(
            PLAN_B_ID, "Plan invierno", Instant.parse("2026-12-08T10:05:00Z")),
        List.of(dayEating("oats", 500)));

    ShoppingListView view = svc.currentView();
    assertThat(view.stale()).isTrue();
    assertThat(view.source()).isEqualTo(ShoppingListSource.PLAN);
    assertThat(view.sourcePlanId()).isEqualTo(PLAN_A_ID);
    assertThat(view.sourcePlanName()).isEqualTo("Plan otoño");

    clock.setInstant(Instant.parse("2026-12-08T10:10:00Z"));
    ShoppingListView regenerated = svc.regenerate();
    assertThat(regenerated.stale()).isFalse();
    assertThat(regenerated.sourcePlanId()).isEqualTo(PLAN_B_ID);
    assertThat(regenerated.sourcePlanName()).isEqualTo("Plan invierno");
  }

  @Test
  void catalogFallbackReportsCatalogSourceAndStaysFreshWhenActivePlanHasNoDaysForThisWeek() {
    MutableClock clock = new MutableClock(Instant.parse("2026-12-08T10:00:00Z"), ZoneOffset.UTC);
    FakePlannedWeekSource planOutOfRange =
        new FakePlannedWeekSource(
            new PlannedWeekSource.PlanInfo(
                PLAN_A_ID, "Plan de julio", Instant.parse("2026-07-01T09:00:00Z")),
            List.of());
    ShoppingListService svc =
        new ShoppingListService(
            lists,
            products,
            new ShoppingBudgetService(products, () -> USER_ID),
            () -> USER_ID,
            CATALOG,
            planOutOfRange,
            foodId -> Optional.empty(),
            clock);

    ShoppingListView view = svc.regenerate();

    assertThat(view.source()).isEqualTo(ShoppingListSource.CATALOG);
    assertThat(view.sourcePlanId()).isNull();
    assertThat(view.sourcePlanName()).isNull();
    // Regenerar quita el aviso incluso cuando el plan activo no cubre esta semana y se cae al
    // catálogo.
    assertThat(view.stale()).isFalse();
  }

  @Test
  void catalogListBecomesStaleWhenAPlanIsActivatedLater() {
    MutableClock clock = new MutableClock(Instant.parse("2026-12-08T10:00:00Z"), ZoneOffset.UTC);
    FakePlannedWeekSource planSource = new FakePlannedWeekSource(null, List.of());
    ShoppingListService svc =
        new ShoppingListService(
            lists,
            products,
            new ShoppingBudgetService(products, () -> USER_ID),
            () -> USER_ID,
            CATALOG,
            planSource,
            foodId -> Optional.empty(),
            clock);

    ShoppingListView initial = svc.regenerate();
    assertThat(initial.source()).isEqualTo(ShoppingListSource.CATALOG);
    assertThat(initial.stale()).isFalse();

    planSource.setActivePlan(
        new PlannedWeekSource.PlanInfo(
            PLAN_A_ID, "Plan recién activado", Instant.parse("2026-12-08T10:05:00Z")),
        List.of(dayEating("oats", 400)));

    assertThat(svc.currentView().stale()).isTrue();
  }

  @Test
  void emptyWeekHasNullSourceAndIsNotStale() {
    FakeListRepository noList = new FakeListRepository();
    noList.hasActiveList = false;
    FakePlannedWeekSource planSource =
        new FakePlannedWeekSource(
            new PlannedWeekSource.PlanInfo(
                PLAN_A_ID, "Plan activo", Instant.parse("2026-12-08T10:05:00Z")),
            List.of(dayEating("oats", 400)));
    ShoppingListService svc =
        new ShoppingListService(
            noList,
            products,
            new ShoppingBudgetService(products, () -> USER_ID),
            () -> USER_ID,
            CATALOG,
            planSource);

    ShoppingListView view = svc.currentView();

    assertThat(view.generatedAt()).isNull();
    assertThat(view.source()).isNull();
    assertThat(view.sourcePlanId()).isNull();
    assertThat(view.sourcePlanName()).isNull();
    assertThat(view.stale()).isFalse();
  }

  /**
   * Nota de #308: entre las 00:00 y la 01:00/02:00 del lunes en Europe/Madrid (aún domingo en UTC),
   * la fecha que selecciona los días del plan y el {@code weekStartDate} guardado en la lista deben
   * coincidir en el lunes nuevo.
   */
  @Test
  void usesTheSameClockZoneDateForPlanWeekSelectionAndWeekStartDate() {
    ZoneId madrid = ZoneId.of("Europe/Madrid");
    // 2026-12-07 00:30 CET = 2026-12-06 23:30 UTC (lunes en Madrid, domingo en UTC).
    Clock madridMondayEarlyMorning = Clock.fixed(Instant.parse("2026-12-06T23:30:00Z"), madrid);
    AtomicReference<LocalDate> requestedDate = new AtomicReference<>();
    PlannedWeekSource capturingSource =
        new PlannedWeekSource() {
          @Override
          public Optional<ActivePlanWeek> activePlanWeek(UUID userId, LocalDate date) {
            requestedDate.set(date);
            return Optional.of(
                new ActivePlanWeek(
                    new PlanInfo(PLAN_A_ID, "Plan Madrid", Instant.parse("2026-12-06T12:00:00Z")),
                    List.of(dayEating("oats", 400))));
          }

          @Override
          public Optional<PlanInfo> activePlanInfo(UUID userId) {
            return Optional.of(
                new PlanInfo(PLAN_A_ID, "Plan Madrid", Instant.parse("2026-12-06T12:00:00Z")));
          }
        };

    FakeListRepository noListYet = new FakeListRepository();
    noListYet.hasActiveList = false;
    ShoppingListService svc =
        new ShoppingListService(
            noListYet,
            products,
            new ShoppingBudgetService(products, () -> USER_ID),
            () -> USER_ID,
            new SingleProductCatalog(
                catalogProductFor("mercadona-oats", "oats", "500", "G", "1.55")),
            capturingSource,
            foodId -> Optional.empty(),
            madridMondayEarlyMorning);

    // La semana vacía también cae en el lunes 7 de Madrid, no en el 30 de noviembre de UTC.
    assertThat(svc.currentView().weekStartDate()).isEqualTo(LocalDate.of(2026, 12, 7));

    ShoppingListView regenerated = svc.regenerate();
    assertThat(requestedDate.get()).isEqualTo(LocalDate.of(2026, 12, 7));
    assertThat(regenerated.weekStartDate()).isEqualTo(LocalDate.of(2026, 12, 7));
  }

  @Test
  void planGeneratedItemsRecordOrderedUsesWithDishNamesAndRequiredGrams() {
    ResolvedDay wednesday =
        new ResolvedDay(
            NutritionDayType.STRENGTH,
            1,
            3,
            null,
            null,
            MacroTargets.none(),
            new NutritionTotals(0, 0, 0, 0),
            null,
            List.of(
                new ResolvedMeal(
                    UUID.randomUUID(),
                    MealType.LUNCH,
                    "Comida",
                    null,
                    false,
                    null,
                    MacroTargets.none(),
                    new NutritionTotals(0, 0, 0, 0),
                    List.of(
                        new ResolvedItem(
                            null,
                            "Pollo con arroz y verduras",
                            460,
                            new NutritionTotals(0, 0, 0, 0),
                            false,
                            null,
                            null,
                            List.of(
                                new ResolvedItem.IngredientNeed("chicken", 200),
                                new ResolvedItem.IngredientNeed("sweet-potato", 150)))))));
    ResolvedDay monday =
        new ResolvedDay(
            NutritionDayType.RUNNING,
            1,
            1,
            null,
            null,
            MacroTargets.none(),
            new NutritionTotals(0, 0, 0, 0),
            null,
            List.of(
                new ResolvedMeal(
                    UUID.randomUUID(),
                    MealType.LUNCH,
                    "Comida",
                    null,
                    false,
                    null,
                    MacroTargets.none(),
                    new NutritionTotals(0, 0, 0, 0),
                    List.of(
                        new ResolvedItem(
                            "chicken",
                            "Pechuga de pollo",
                            280,
                            new NutritionTotals(0, 0, 0, 0),
                            false,
                            null,
                            null)))));

    // Pasamos los días desordenados a propósito: los usos deben quedar ordenados de lunes a
    // domingo.
    ShoppingListService svc =
        serviceFollowing(
            List.of(wednesday, monday),
            List.of(catalogProductFor("mercadona-chicken", "chicken", "500", "G", "4.50")));

    ShoppingListView view = svc.regenerate();

    ShoppingListView.Entry chicken =
        view.items().stream()
            .filter(entry -> entry.productId().equals("mercadona-chicken"))
            .findFirst()
            .orElseThrow();
    assertThat(chicken.quantity()).isEqualTo(1);
    assertThat(chicken.requiredGrams()).isEqualByComparingTo("480.0");
    assertThat(chicken.uses())
        .containsExactly(
            new ShoppingListItemUse(
                DayOfWeek.MONDAY, MealType.LUNCH, "Comida", null, new BigDecimal("280.0")),
            new ShoppingListItemUse(
                DayOfWeek.WEDNESDAY,
                MealType.LUNCH,
                "Comida",
                "Pollo con arroz y verduras",
                new BigDecimal("200.0")));

    // Un alimento del plan sin producto catalogado también conserva sus usos y gramos pedidos.
    ShoppingListView.Entry uncatalogued =
        view.items().stream()
            .filter(entry -> entry.productId().equals("sweet-potato"))
            .findFirst()
            .orElseThrow();
    assertThat(uncatalogued.requiredGrams()).isEqualByComparingTo("150.0");
    assertThat(uncatalogued.uses())
        .containsExactly(
            new ShoppingListItemUse(
                DayOfWeek.WEDNESDAY,
                MealType.LUNCH,
                "Comida",
                "Pollo con arroz y verduras",
                new BigDecimal("150.0")));
  }

  @Test
  void catalogFallbackItemsNeverFabricateUses() {
    ShoppingListView view = service.regenerate();

    assertThat(view.source()).isEqualTo(ShoppingListSource.CATALOG);
    assertThat(view.uncovered()).isEmpty();
    assertThat(view.items())
        .isNotEmpty()
        .allSatisfy(
            entry -> {
              assertThat(entry.uses()).isEmpty();
              assertThat(entry.requiredGrams()).isNull();
            });
  }

  @Test
  void surfacesInstructionsOnlyInstructionsWithItemsAndUnresolvedEntriesWithoutAddingCost() {
    ResolvedDay sunday =
        new ResolvedDay(
            NutritionDayType.STRENGTH,
            1,
            7,
            null,
            null,
            MacroTargets.none(),
            new NutritionTotals(0, 0, 0, 0),
            null,
            List.of(
                new ResolvedMeal(
                    UUID.randomUUID(),
                    MealType.LUNCH,
                    "Comida",
                    null,
                    false,
                    "Comida libre controlada: una proteína, un carbohidrato y una verdura.",
                    MacroTargets.none(),
                    new NutritionTotals(0, 0, 0, 0),
                    List.of()),
                new ResolvedMeal(
                    UUID.randomUUID(),
                    MealType.DINNER,
                    "Cena",
                    null,
                    false,
                    "Pescado o huevos, a elegir.",
                    MacroTargets.none(),
                    new NutritionTotals(0, 0, 0, 0),
                    List.of(
                        new ResolvedItem(
                            "oats",
                            "Avena",
                            100,
                            new NutritionTotals(0, 0, 0, 0),
                            false,
                            null,
                            null)))));
    ResolvedDay monday =
        new ResolvedDay(
            NutritionDayType.RUNNING,
            1,
            1,
            null,
            null,
            MacroTargets.none(),
            new NutritionTotals(0, 0, 0, 0),
            null,
            List.of(
                new ResolvedMeal(
                    UUID.randomUUID(),
                    MealType.SNACK,
                    "Merienda",
                    null,
                    false,
                    "Con una pieza de fruta. El Excel no dice cuál.",
                    MacroTargets.none(),
                    new NutritionTotals(0, 0, 0, 0),
                    List.of(
                        new ResolvedItem(
                            "oats",
                            "Avena",
                            100,
                            new NutritionTotals(0, 0, 0, 0),
                            false,
                            null,
                            null))),
                new ResolvedMeal(
                    UUID.randomUUID(),
                    MealType.DINNER,
                    "Cena",
                    null,
                    false,
                    null,
                    MacroTargets.none(),
                    new NutritionTotals(0, 0, 0, 0),
                    List.of(
                        new ResolvedItem(
                            null,
                            "receta-borrada",
                            0,
                            new NutritionTotals(0, 0, 0, 0),
                            false,
                            null,
                            "receta-borrada"),
                        new ResolvedItem(
                            "alimento-borrado",
                            "alimento-borrado",
                            0,
                            new NutritionTotals(0, 0, 0, 0),
                            false,
                            null,
                            "alimento-borrado")))));

    CatalogStoreProduct oatsProduct =
        catalogProductFor("mercadona-oats", "oats", "500", "G", "1.55");
    FakeProductRepository oatsProducts =
        new FakeProductRepository("oats", true, new BigDecimal("1.55"), "mercadona-oats");

    // Baseline plan with ONLY the 200 g of oats and zero uncovered entries.
    ShoppingListService baselineSvc =
        new ShoppingListService(
            new FakeListRepository(),
            oatsProducts,
            new ShoppingBudgetService(oatsProducts, () -> USER_ID),
            () -> USER_ID,
            new SingleProductCatalog(oatsProduct),
            new FakePlannedWeekSource(
                new PlannedWeekSource.PlanInfo(PLAN_A_ID, "Plan base", GENERATED_AT),
                List.of(dayEating("oats", 200))));
    ShoppingListView baseline = baselineSvc.regenerate();

    // Plan with the same 200 g of oats PLUS instructions-only, instructions-with-items, and
    // unresolved recipe/food lines (passed out of day order to verify Monday..Sunday sorting).
    ShoppingListService withUncoveredSvc =
        new ShoppingListService(
            new FakeListRepository(),
            oatsProducts,
            new ShoppingBudgetService(oatsProducts, () -> USER_ID),
            () -> USER_ID,
            new SingleProductCatalog(oatsProduct),
            new FakePlannedWeekSource(
                new PlannedWeekSource.PlanInfo(PLAN_A_ID, "Plan con huecos", GENERATED_AT),
                List.of(sunday, monday)));
    ShoppingListView withUncovered = withUncoveredSvc.regenerate();

    assertThat(withUncovered.items()).hasSize(1);
    assertThat(withUncovered.uncovered())
        .containsExactly(
            new ShoppingListUncoveredItem(
                DayOfWeek.MONDAY,
                MealType.SNACK,
                "Merienda",
                ShoppingListUncoveredReason.INSTRUCTIONS_WITH_ITEMS,
                "Con una pieza de fruta. El Excel no dice cuál."),
            new ShoppingListUncoveredItem(
                DayOfWeek.MONDAY,
                MealType.DINNER,
                "Cena",
                ShoppingListUncoveredReason.UNRESOLVED,
                "Receta no encontrada: receta-borrada"),
            new ShoppingListUncoveredItem(
                DayOfWeek.MONDAY,
                MealType.DINNER,
                "Cena",
                ShoppingListUncoveredReason.UNRESOLVED,
                "Alimento no encontrado: alimento-borrado"),
            new ShoppingListUncoveredItem(
                DayOfWeek.SUNDAY,
                MealType.LUNCH,
                "Comida",
                ShoppingListUncoveredReason.INSTRUCTIONS_ONLY,
                "Comida libre controlada: una proteína, un carbohidrato y una verdura."),
            new ShoppingListUncoveredItem(
                DayOfWeek.SUNDAY,
                MealType.DINNER,
                "Cena",
                ShoppingListUncoveredReason.INSTRUCTIONS_WITH_ITEMS,
                "Pescado o huevos, a elegir."));

    // Ningún aviso aporta coste al presupuesto.
    assertThat(withUncovered.budget().weeklyEur())
        .isEqualByComparingTo(baseline.budget().weeklyEur())
        .isEqualByComparingTo("1.55");
    assertThat(withUncovered.budget().monthlyEur())
        .isEqualByComparingTo(baseline.budget().monthlyEur());
  }

  @Test
  void rejectsUncoveredEntriesOnCatalogActiveShoppingList() {
    assertThatThrownBy(
            () ->
                new ActiveShoppingList(
                    "list1",
                    LocalDate.of(2026, 7, 6),
                    ShoppingListStatus.ACTIVE,
                    null,
                    List.of(),
                    GENERATED_AT,
                    ShoppingListSource.CATALOG,
                    null,
                    List.of(
                        new ShoppingListUncoveredItem(
                            DayOfWeek.SUNDAY,
                            MealType.LUNCH,
                            "Comida",
                            ShoppingListUncoveredReason.INSTRUCTIONS_ONLY,
                            "Comida libre"))))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("uncovered");
  }

  @Test
  void computesUnitPackagesFromFoodUnitWeightAndMarksUncalculableItems() {
    CatalogStoreProduct eggs =
        catalogProductFor("mercadona-eggs", "Huevos grandes L", "eggs", "12", "UD", "3.05");
    CatalogStoreProduct batata =
        catalogProductFor("mercadona-69239", "Batata", "sweet-potato", "0.45", "KG", "1.10");
    CatalogStoreProduct mysteryFruit =
        catalogProductFor("mercadona-mystery", "Fruta sin peso", "mystery", null, null, "2.00");
    CatalogStoreProduct unitWithoutWeight =
        catalogProductFor("mercadona-kiwis", "Kiwis", "kiwi", "6", "UD", "2.50");

    StoreProductRepository catalog =
        new StoreProductRepository() {
          @Override
          public List<CatalogStoreProduct> findAll(String store) {
            return List.of(eggs, batata, mysteryFruit, unitWithoutWeight);
          }

          @Override
          public Optional<CatalogStoreProduct> findById(String id) {
            return Optional.empty();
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

    FoodCatalogRepository foodCatalog =
        new FoodCatalogRepository() {
          private final List<CatalogFood> all =
              List.of(
                  new CatalogFood(
                      "eggs",
                      "Huevos",
                      new BigDecimal("120.0"),
                      143,
                      new BigDecimal("13.0"),
                      new BigDecimal("1.0"),
                      new BigDecimal("10.0"),
                      null,
                      null,
                      null,
                      null,
                      "PROTEINA",
                      null,
                      null,
                      new BigDecimal("60.0")));

          @Override
          public List<CatalogFood> findAll() {
            return all;
          }

          @Override
          public Optional<CatalogFood> findById(String id) {
            return all.stream().filter(food -> food.id().equals(id)).findFirst();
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

    // 14 servings of 120 g eggs (1680 g) + 500 g batata + 300 g mystery + 300 g kiwi
    List<ResolvedDay> days = new ArrayList<>();
    for (int d = 1; d <= 7; d++) {
      List<ResolvedItem> items = new ArrayList<>();
      items.add(resolvedItem("eggs", "Huevos", 120.0));
      items.add(resolvedItem("eggs", "Huevos", 120.0));
      if (d == 1) {
        items.add(resolvedItem("sweet-potato", "Batata", 500.0));
        items.add(resolvedItem("mystery", "Fruta sin peso", 300.0));
        items.add(resolvedItem("kiwi", "Kiwis", 300.0));
      }
      days.add(
          new ResolvedDay(
              NutritionDayType.STRENGTH,
              1,
              d,
              null,
              null,
              MacroTargets.none(),
              new NutritionTotals(0, 0, 0, 0),
              null,
              List.of(
                  new ResolvedMeal(
                      UUID.randomUUID(),
                      MealType.BREAKFAST,
                      "Desayuno",
                      null,
                      false,
                      null,
                      MacroTargets.none(),
                      new NutritionTotals(0, 0, 0, 0),
                      items))));
    }

    FakePlannedWeekSource planSource =
        new FakePlannedWeekSource(
            new PlannedWeekSource.PlanInfo(PLAN_A_ID, "Plan #306", GENERATED_AT), days);
    FakeListRepository freshLists = new FakeListRepository();
    ShoppingProductRepository emptyProducts =
        new ShoppingProductRepository() {
          @Override
          public List<StoredShoppingProduct> findAllByOwner(UUID userId) {
            return List.of();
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

    ShoppingListService svc =
        new ShoppingListService(
            freshLists,
            emptyProducts,
            new ShoppingBudgetService(emptyProducts, () -> USER_ID),
            () -> USER_ID,
            catalog,
            planSource,
            id -> Optional.empty(),
            Clock.fixed(GENERATED_AT, ZoneOffset.UTC),
            foodCatalog);

    ShoppingListView view = svc.regenerate();

    Map<String, ShoppingListView.Entry> byProduct =
        view.items().stream()
            .collect(java.util.stream.Collectors.toMap(ShoppingListView.Entry::productId, e -> e));

    assertThat(byProduct.get("mercadona-eggs").quantity()).isEqualTo(3);
    assertThat(byProduct.get("mercadona-eggs").quantityCalculated()).isTrue();

    assertThat(byProduct.get("mercadona-69239").quantity()).isEqualTo(2);
    assertThat(byProduct.get("mercadona-69239").quantityCalculated()).isTrue();

    assertThat(byProduct.get("mercadona-mystery").quantity()).isEqualTo(1);
    assertThat(byProduct.get("mercadona-mystery").quantityCalculated()).isFalse();

    assertThat(byProduct.get("mercadona-kiwis").quantity()).isEqualTo(1);
    assertThat(byProduct.get("mercadona-kiwis").quantityCalculated()).isFalse();
  }

  private static ResolvedItem resolvedItem(String foodId, String label, double grams) {
    return new ResolvedItem(
        foodId, label, grams, new NutritionTotals(0, 0, 0, 0), false, null, null);
  }

  private static final class FakePlannedWeekSource implements PlannedWeekSource {
    private PlanInfo activePlan;
    private List<ResolvedDay> activeDays;
    private final Map<UUID, PlanInfo> knownPlans = new HashMap<>();

    FakePlannedWeekSource(PlanInfo activePlan, List<ResolvedDay> activeDays) {
      setActivePlan(activePlan, activeDays);
    }

    void setActivePlan(PlanInfo plan, List<ResolvedDay> days) {
      this.activePlan = plan;
      this.activeDays = days;
      if (plan != null) {
        knownPlans.put(plan.id(), plan);
      }
    }

    @Override
    public Optional<ActivePlanWeek> activePlanWeek(UUID userId, LocalDate date) {
      if (activePlan == null) {
        return Optional.empty();
      }
      return Optional.of(new ActivePlanWeek(activePlan, activeDays));
    }

    @Override
    public Optional<PlanInfo> activePlanInfo(UUID userId) {
      return Optional.ofNullable(activePlan);
    }

    @Override
    public Optional<PlanInfo> planInfo(UUID userId, UUID planId) {
      return Optional.ofNullable(knownPlans.get(planId));
    }
  }

  private static final class MutableClock extends Clock {
    private Instant instant;
    private final ZoneId zone;

    MutableClock(Instant instant, ZoneId zone) {
      this.instant = instant;
      this.zone = zone;
    }

    void setInstant(Instant instant) {
      this.instant = instant;
    }

    @Override
    public ZoneId getZone() {
      return zone;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return new MutableClock(instant, zone);
    }

    @Override
    public Instant instant() {
      return instant;
    }
  }
}
