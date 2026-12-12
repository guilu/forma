package dev.diegobarrioh.forma.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.diegobarrioh.forma.domain.ShoppingListItem;
import dev.diegobarrioh.forma.domain.ShoppingListItemOrigin;
import dev.diegobarrioh.forma.domain.ShoppingListSource;
import dev.diegobarrioh.forma.domain.ShoppingListStatus;
import dev.diegobarrioh.forma.domain.ShoppingUnit;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * Pure unit tests for {@link ShoppingListManualItemResolver} (issue #324): catalog/food/free-text
 * resolution, validation, same-week survival vs week-change drop, and manual cost recalculation.
 */
class ShoppingListManualItemResolverTest {

  private static final LocalDate WEEK_1 = LocalDate.of(2026, 7, 6);
  private static final LocalDate WEEK_2 = LocalDate.of(2026, 7, 13);

  private final ShoppingListManualItemResolver resolver = new ShoppingListManualItemResolver();

  @Test
  void resolvesStoreProductUsingOwnerOverridePriceWhenPresent() {
    CatalogStoreProduct sp =
        ShoppingListServiceTestBuilder.storeProduct("sp-oil", "olive-oil", "1", "L", "4.80", true);
    StoredShoppingProduct own =
        ShoppingListServiceTestBuilder.ownProduct("own-oil", "sp-oil", "olive-oil", "5.10");
    ShoppingListPlanBuilder.Catalog catalog =
        new ShoppingListPlanBuilder.Catalog(List.of(sp), List.of(own), Map.of());

    ShoppingListItem item =
        resolver.resolve(
            new AddManualShoppingItem("sp-oil", null, null, 2, ShoppingUnit.UD, null), catalog);

    assertThat(item.origin()).isEqualTo(ShoppingListItemOrigin.MANUAL);
    assertThat(item.productId()).isEqualTo("own-oil");
    assertThat(item.foodId()).isEqualTo("olive-oil");
    assertThat(item.customName()).isNull();
    assertThat(item.quantity()).isEqualTo(2);
    assertThat(item.estimatedCostEur()).isEqualByComparingTo("10.20");
  }

  @Test
  void resolvesFoodWithBestAvailableStoreProductOrWithoutPriceWhenUncatalogued() {
    CatalogFood banana = ShoppingListServiceTestBuilder.catalogFood("banana", null, 5, false);
    CatalogFood mango = ShoppingListServiceTestBuilder.catalogFood("mango", null, 5, false);
    CatalogStoreProduct cheapBanana =
        ShoppingListServiceTestBuilder.storeProduct("sp-ban-1", "banana", "1", "KG", "1.60", true);
    CatalogStoreProduct priceyBanana =
        ShoppingListServiceTestBuilder.storeProduct("sp-ban-2", "banana", "1", "KG", "2.40", true);
    ShoppingListPlanBuilder.Catalog catalog =
        new ShoppingListPlanBuilder.Catalog(
            List.of(priceyBanana, cheapBanana),
            List.of(),
            Map.of("banana", banana, "mango", mango));

    ShoppingListItem withProduct =
        resolver.resolve(
            new AddManualShoppingItem(null, "banana", null, 3, ShoppingUnit.UD, "Una fruta"),
            catalog);
    assertThat(withProduct.productId()).isEqualTo("sp-ban-1");
    assertThat(withProduct.foodId()).isEqualTo("banana");
    assertThat(withProduct.estimatedCostEur()).isEqualByComparingTo("4.80");
    assertThat(withProduct.uncoveredText()).isEqualTo("Una fruta");

    ShoppingListItem uncatalogued =
        resolver.resolve(
            new AddManualShoppingItem(null, "mango", null, 2, ShoppingUnit.UD, null), catalog);
    assertThat(uncatalogued.productId()).isEqualTo("mango");
    assertThat(uncatalogued.foodId()).isEqualTo("mango");
    assertThat(uncatalogued.estimatedCostEur()).isNull();
  }

  @Test
  void resolvesFreeTextItemWithoutPrice() {
    ShoppingListItem item =
        resolver.resolve(
            new AddManualShoppingItem(null, null, "Papel de cocina", 2, ShoppingUnit.PAQUETE, null),
            ShoppingListPlanBuilder.Catalog.EMPTY);

    assertThat(item.isManual()).isTrue();
    assertThat(item.productId()).isNull();
    assertThat(item.customName()).isEqualTo("Papel de cocina");
    assertThat(item.quantity()).isEqualTo(2);
    assertThat(item.unit()).isEqualTo(ShoppingUnit.PAQUETE);
    assertThat(item.estimatedCostEur()).isNull();
  }

  @Test
  void rejectsMissingOrConflictingSourcesAndUnknownCatalogReferences() {
    assertThatThrownBy(
            () ->
                resolver.resolve(
                    new AddManualShoppingItem(null, null, null, 1, ShoppingUnit.UD, null),
                    ShoppingListPlanBuilder.Catalog.EMPTY))
        .isInstanceOf(ValidationException.class);

    assertThatThrownBy(
            () ->
                resolver.resolve(
                    new AddManualShoppingItem("sp1", null, "Papel", 1, ShoppingUnit.UD, null),
                    ShoppingListPlanBuilder.Catalog.EMPTY))
        .isInstanceOf(ValidationException.class);

    assertThatThrownBy(
            () ->
                resolver.resolve(
                    new AddManualShoppingItem("missing-sp", null, null, 1, ShoppingUnit.UD, null),
                    ShoppingListPlanBuilder.Catalog.EMPTY))
        .isInstanceOf(NotFoundException.class);

    assertThatThrownBy(
            () ->
                resolver.resolve(
                    new AddManualShoppingItem(null, "missing-food", null, 1, ShoppingUnit.UD, null),
                    ShoppingListPlanBuilder.Catalog.EMPTY))
        .isInstanceOf(NotFoundException.class);
  }

  @Test
  void preservesManualItemsWithinSameWeekAndDropsThemOnWeekChange() {
    ShoppingListItem planItem =
        new ShoppingListItem("p1", 1, new BigDecimal("2.00"), true, ShoppingUnit.UD, 2);
    ShoppingListItem manualItem =
        ShoppingListItem.manualText("Fruta", 7, ShoppingUnit.UD, "Una pieza de fruta.")
            .withChecked(true);
    ActiveShoppingList week1List =
        new ActiveShoppingList(
            "list-1",
            WEEK_1,
            ShoppingListStatus.ACTIVE,
            null,
            List.of(
                new StoredShoppingListItem("i1", planItem),
                new StoredShoppingListItem("i2", manualItem)),
            Instant.parse("2026-07-06T08:00:00Z"),
            ShoppingListSource.PLAN,
            null);

    assertThat(resolver.survivingManualItems(Optional.of(week1List), WEEK_1))
        .containsExactly(manualItem);
    assertThat(resolver.survivingManualItems(Optional.of(week1List), WEEK_2)).isEmpty();
  }

  @Test
  void recalculatesManualCostForPricedProductAndKeepsNullForFreeText() {
    ShoppingListItem freeText = ShoppingListItem.manualText("Café", 1, ShoppingUnit.UD, null);
    assertThat(resolver.recalculateManualCost(freeText, 3, Map.of(), Map.of())).isNull();

    StoredShoppingProduct own =
        ShoppingListServiceTestBuilder.ownProduct("own-1", "sp-1", null, "2.25");
    ShoppingListItem productBacked =
        ShoppingListItem.manualProduct(
            "own-1", null, 1, new BigDecimal("2.25"), ShoppingUnit.UD, null);
    assertThat(resolver.recalculateManualCost(productBacked, 4, Map.of("own-1", own), Map.of()))
        .isEqualByComparingTo("9.00");
  }
}
