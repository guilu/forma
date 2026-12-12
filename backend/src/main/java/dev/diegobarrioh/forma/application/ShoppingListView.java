package dev.diegobarrioh.forma.application;

import dev.diegobarrioh.forma.domain.ShoppingBudget;
import dev.diegobarrioh.forma.domain.ShoppingCategory;
import dev.diegobarrioh.forma.domain.ShoppingListItemOrigin;
import dev.diegobarrioh.forma.domain.ShoppingListItemUse;
import dev.diegobarrioh.forma.domain.ShoppingListSource;
import dev.diegobarrioh.forma.domain.ShoppingListStatus;
import dev.diegobarrioh.forma.domain.ShoppingListUncoveredItem;
import dev.diegobarrioh.forma.domain.ShoppingUnit;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * A fully-resolved read model of the weekly shopping list (FOR-39): items with product names, plus
 * the computed budget. Product ids are resolved to names here so the delivery layer maps 1:1.
 *
 * @param weekStartDate the list's week start
 * @param status the list status
 * @param items resolved item entries
 * @param budget the weekly + monthly budget
 * @param generatedAt when this list was generated/created (FOR-108); null when never generated
 * @param source whether this list came from the active plan or the catalog; null when never
 *     generated
 * @param sourcePlanId id of the plan this list was generated from when {@code source == PLAN}
 * @param sourcePlanName display name of the plan this list was generated from when still present
 * @param stale true when the active plan changed or was edited after {@code generatedAt}, or when a
 *     list generated from the plan belongs to an earlier week than the current one
 * @param uncovered planned meals and unresolved lines not covered by this list (issue #305); empty
 *     for catalog lists or when no list has been generated yet
 */
public record ShoppingListView(
    LocalDate weekStartDate,
    ShoppingListStatus status,
    List<Entry> items,
    ShoppingBudget budget,
    Instant generatedAt,
    ShoppingListSource source,
    UUID sourcePlanId,
    String sourcePlanName,
    boolean stale,
    List<ShoppingListUncoveredItem> uncovered) {

  public ShoppingListView {
    items = items == null ? List.of() : List.copyOf(items);
    uncovered = uncovered == null ? List.of() : List.copyOf(uncovered);
  }

  public ShoppingListView(
      LocalDate weekStartDate,
      ShoppingListStatus status,
      List<Entry> items,
      ShoppingBudget budget,
      Instant generatedAt,
      ShoppingListSource source,
      UUID sourcePlanId,
      String sourcePlanName,
      boolean stale) {
    this(
        weekStartDate,
        status,
        items,
        budget,
        generatedAt,
        source,
        sourcePlanId,
        sourcePlanName,
        stale,
        List.of());
  }

  public ShoppingListView(
      LocalDate weekStartDate,
      ShoppingListStatus status,
      List<Entry> items,
      ShoppingBudget budget,
      Instant generatedAt) {
    this(weekStartDate, status, items, budget, generatedAt, null, null, null, false, List.of());
  }

  /**
   * One checklist entry.
   *
   * @param id the item id (used to toggle checked)
   * @param productId the FOR-36 product id (FOR-106) — lets the UI resolve product edits by id
   * @param productName resolved product name
   * @param category resolved product category (FOR-106); {@link ShoppingCategory#OTROS} when the
   *     product id no longer resolves, mirroring the {@code productName} fallback
   * @param quantity units/packages
   * @param catalogued whether {@code productId} resolves to an editable shopping product
   * @param estimatedCostEur line cost, derived live from the resolved product's current price ×
   *     {@code quantity} ({@link dev.diegobarrioh.forma.application.ShoppingListService}); falls
   *     back to the last stored snapshot when the product no longer resolves
   * @param checked checked state
   * @param unit unit of measure for {@code quantity} (FOR-108)
   * @param servings number of servings this line represents (FOR-108); {@code null} when the
   *     resolved product is not linked to a nutrition food, mirroring the {@code category} fallback
   *     — never fabricated for non-food items
   * @param productUrl provider link-out target resolved from {@code ShoppingProduct.url} (FOR-109);
   *     {@code null} when the product does not resolve or has no stored URL — never a broken link
   * @param requiredGrams total weekly grams required by the plan across {@code uses} (issue #304);
   *     {@code null} for catalog-fallback or manual items without plan uses
   * @param uses ordered list of plan days/meals/dishes where this item is used (issue #304); empty
   *     when the item was not generated from a nutrition plan
   * @param quantityCalculated whether {@code quantity} was actually calculated from plan grams and
   *     package/unit weight (issue #306); {@code false} flags a provisional quantity in the UI
   * @param foodId catalog food id when linked or generated from a plan (issue #307); nullable
   * @param pantryDeductedGrams grams deducted from non-expired pantry stock at generation time
   *     (issue #307); {@code 0} when nothing was deducted
   * @param coveredByPantry true when {@code quantity == 0} because the pantry covers the full
   *     weekly requirement (issue #307)
   * @param priceSyncedAt when the item's price was last synced from the shop or checked manually
   *     (issue #318); {@code null} when never synced/checked or when the item has no price
   * @param priceAgeDays full days elapsed since {@code priceSyncedAt} (issue #318); {@code null}
   *     when {@code priceSyncedAt} is null
   * @param priceStale true when the item has a price that is older than the freshness threshold or
   *     comes from a shop-linked product that has never been synced (issue #318)
   * @param productAvailable false when the chosen catalog store product is marked unavailable in
   *     the shop (issue #318); true otherwise
   * @param origin whether this entry was generated from the plan/catalog ({@link
   *     ShoppingListItemOrigin#PLAN}) or added manually ({@link ShoppingListItemOrigin#MANUAL},
   *     issue #324)
   */
  public record Entry(
      String id,
      String productId,
      String productName,
      ShoppingCategory category,
      int quantity,
      boolean catalogued,
      BigDecimal estimatedCostEur,
      boolean checked,
      ShoppingUnit unit,
      Integer servings,
      String productUrl,
      String packageSize,
      BigDecimal unitPriceEur,
      String imageUrl,
      BigDecimal requiredGrams,
      List<ShoppingListItemUse> uses,
      boolean quantityCalculated,
      String foodId,
      BigDecimal pantryDeductedGrams,
      boolean coveredByPantry,
      Instant priceSyncedAt,
      Integer priceAgeDays,
      boolean priceStale,
      boolean productAvailable,
      ShoppingListItemOrigin origin) {

    public Entry {
      uses = uses == null ? List.of() : List.copyOf(uses);
      pantryDeductedGrams = pantryDeductedGrams == null ? BigDecimal.ZERO : pantryDeductedGrams;
      origin = origin == null ? ShoppingListItemOrigin.PLAN : origin;
    }

    public Entry(
        String id,
        String productId,
        String productName,
        ShoppingCategory category,
        int quantity,
        boolean catalogued,
        BigDecimal estimatedCostEur,
        boolean checked,
        ShoppingUnit unit,
        Integer servings,
        String productUrl,
        String packageSize,
        BigDecimal unitPriceEur,
        String imageUrl,
        BigDecimal requiredGrams,
        List<ShoppingListItemUse> uses,
        boolean quantityCalculated,
        String foodId,
        BigDecimal pantryDeductedGrams,
        boolean coveredByPantry,
        Instant priceSyncedAt,
        Integer priceAgeDays,
        boolean priceStale,
        boolean productAvailable) {
      this(
          id,
          productId,
          productName,
          category,
          quantity,
          catalogued,
          estimatedCostEur,
          checked,
          unit,
          servings,
          productUrl,
          packageSize,
          unitPriceEur,
          imageUrl,
          requiredGrams,
          uses,
          quantityCalculated,
          foodId,
          pantryDeductedGrams,
          coveredByPantry,
          priceSyncedAt,
          priceAgeDays,
          priceStale,
          productAvailable,
          ShoppingListItemOrigin.PLAN);
    }

    public Entry(
        String id,
        String productId,
        String productName,
        ShoppingCategory category,
        int quantity,
        boolean catalogued,
        BigDecimal estimatedCostEur,
        boolean checked,
        ShoppingUnit unit,
        Integer servings,
        String productUrl,
        String packageSize,
        BigDecimal unitPriceEur,
        String imageUrl,
        BigDecimal requiredGrams,
        List<ShoppingListItemUse> uses,
        boolean quantityCalculated,
        String foodId,
        BigDecimal pantryDeductedGrams,
        boolean coveredByPantry) {
      this(
          id,
          productId,
          productName,
          category,
          quantity,
          catalogued,
          estimatedCostEur,
          checked,
          unit,
          servings,
          productUrl,
          packageSize,
          unitPriceEur,
          imageUrl,
          requiredGrams,
          uses,
          quantityCalculated,
          foodId,
          pantryDeductedGrams,
          coveredByPantry,
          null,
          null,
          false,
          true);
    }

    public Entry(
        String id,
        String productId,
        String productName,
        ShoppingCategory category,
        int quantity,
        boolean catalogued,
        BigDecimal estimatedCostEur,
        boolean checked,
        ShoppingUnit unit,
        Integer servings,
        String productUrl,
        String packageSize,
        BigDecimal unitPriceEur,
        String imageUrl,
        BigDecimal requiredGrams,
        List<ShoppingListItemUse> uses,
        boolean quantityCalculated) {
      this(
          id,
          productId,
          productName,
          category,
          quantity,
          catalogued,
          estimatedCostEur,
          checked,
          unit,
          servings,
          productUrl,
          packageSize,
          unitPriceEur,
          imageUrl,
          requiredGrams,
          uses,
          quantityCalculated,
          null,
          BigDecimal.ZERO,
          false);
    }

    public Entry(
        String id,
        String productId,
        String productName,
        ShoppingCategory category,
        int quantity,
        boolean catalogued,
        BigDecimal estimatedCostEur,
        boolean checked,
        ShoppingUnit unit,
        Integer servings,
        String productUrl,
        String packageSize,
        BigDecimal unitPriceEur,
        String imageUrl,
        BigDecimal requiredGrams,
        List<ShoppingListItemUse> uses) {
      this(
          id,
          productId,
          productName,
          category,
          quantity,
          catalogued,
          estimatedCostEur,
          checked,
          unit,
          servings,
          productUrl,
          packageSize,
          unitPriceEur,
          imageUrl,
          requiredGrams,
          uses,
          true);
    }

    public Entry(
        String id,
        String productId,
        String productName,
        ShoppingCategory category,
        int quantity,
        boolean catalogued,
        BigDecimal estimatedCostEur,
        boolean checked,
        ShoppingUnit unit,
        Integer servings,
        String productUrl) {
      this(
          id,
          productId,
          productName,
          category,
          quantity,
          catalogued,
          estimatedCostEur,
          checked,
          unit,
          servings,
          productUrl,
          null,
          null,
          null,
          null,
          List.of());
    }

    public Entry(
        String id,
        String productId,
        String productName,
        ShoppingCategory category,
        int quantity,
        boolean catalogued,
        BigDecimal estimatedCostEur,
        boolean checked,
        ShoppingUnit unit,
        Integer servings,
        String productUrl,
        String packageSize,
        BigDecimal unitPriceEur) {
      this(
          id,
          productId,
          productName,
          category,
          quantity,
          catalogued,
          estimatedCostEur,
          checked,
          unit,
          servings,
          productUrl,
          packageSize,
          unitPriceEur,
          null,
          null,
          List.of());
    }

    public Entry(
        String id,
        String productId,
        String productName,
        ShoppingCategory category,
        int quantity,
        boolean catalogued,
        BigDecimal estimatedCostEur,
        boolean checked,
        ShoppingUnit unit,
        Integer servings,
        String productUrl,
        String packageSize,
        BigDecimal unitPriceEur,
        String imageUrl) {
      this(
          id,
          productId,
          productName,
          category,
          quantity,
          catalogued,
          estimatedCostEur,
          checked,
          unit,
          servings,
          productUrl,
          packageSize,
          unitPriceEur,
          imageUrl,
          null,
          List.of());
    }
  }
}
