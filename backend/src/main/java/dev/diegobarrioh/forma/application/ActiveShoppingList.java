package dev.diegobarrioh.forma.application;

import dev.diegobarrioh.forma.domain.ShoppingList;
import dev.diegobarrioh.forma.domain.ShoppingListSource;
import dev.diegobarrioh.forma.domain.ShoppingListStatus;
import dev.diegobarrioh.forma.domain.ShoppingListUncoveredItem;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * A persisted weekly shopping list with its stored (id-bearing) items (FOR-39).
 *
 * @param id the stored list's id
 * @param weekStartDate the list's week start
 * @param status the list status
 * @param notes optional note
 * @param items the list's items, each with its id
 * @param generatedAt when this list was generated/created (FOR-108)
 * @param source whether this list came from the active nutrition plan or the full catalog
 * @param sourcePlanId the nutrition plan id it was generated from when {@code source == PLAN}; may
 *     be null if that plan was later deleted (ON DELETE SET NULL) or when {@code source == CATALOG}
 * @param uncovered planned meals and unresolved lines not covered by this list (issue #305); always
 *     empty when {@code source == CATALOG}
 * @param catalogFingerprint SHA-256 hex digest of the plan demand and catalog/package inputs used
 *     to build this list (issue #322); {@code null} for legacy lists predating V78 and always
 *     {@code null} when {@code source == CATALOG}
 */
public record ActiveShoppingList(
    String id,
    LocalDate weekStartDate,
    ShoppingListStatus status,
    String notes,
    List<StoredShoppingListItem> items,
    Instant generatedAt,
    ShoppingListSource source,
    UUID sourcePlanId,
    List<ShoppingListUncoveredItem> uncovered,
    String catalogFingerprint) {

  public ActiveShoppingList {
    Objects.requireNonNull(source, "source must not be null");
    uncovered = uncovered == null ? List.of() : List.copyOf(uncovered);
    if (catalogFingerprint != null && catalogFingerprint.isBlank()) {
      catalogFingerprint = null;
    }
    if (source == ShoppingListSource.CATALOG && sourcePlanId != null) {
      throw new IllegalArgumentException("sourcePlanId must be null when source is CATALOG");
    }
    if (source == ShoppingListSource.CATALOG && !uncovered.isEmpty()) {
      throw new IllegalArgumentException("uncovered must be empty when source is CATALOG");
    }
    if (source == ShoppingListSource.CATALOG && catalogFingerprint != null) {
      throw new IllegalArgumentException("catalogFingerprint must be null when source is CATALOG");
    }
  }

  public ActiveShoppingList(
      String id,
      LocalDate weekStartDate,
      ShoppingListStatus status,
      String notes,
      List<StoredShoppingListItem> items,
      Instant generatedAt,
      ShoppingListSource source,
      UUID sourcePlanId,
      List<ShoppingListUncoveredItem> uncovered) {
    this(
        id,
        weekStartDate,
        status,
        notes,
        items,
        generatedAt,
        source,
        sourcePlanId,
        uncovered,
        null);
  }

  public ActiveShoppingList(
      String id,
      LocalDate weekStartDate,
      ShoppingListStatus status,
      String notes,
      List<StoredShoppingListItem> items,
      Instant generatedAt,
      ShoppingListSource source,
      UUID sourcePlanId) {
    this(
        id,
        weekStartDate,
        status,
        notes,
        items,
        generatedAt,
        source,
        sourcePlanId,
        List.of(),
        null);
  }

  public ActiveShoppingList(
      String id,
      LocalDate weekStartDate,
      ShoppingListStatus status,
      String notes,
      List<StoredShoppingListItem> items,
      Instant generatedAt) {
    this(
        id,
        weekStartDate,
        status,
        notes,
        items,
        generatedAt,
        ShoppingListSource.CATALOG,
        null,
        List.of(),
        null);
  }

  /** The domain {@link ShoppingList} (drops item ids), for budgeting and rules. */
  public ShoppingList toDomain() {
    return new ShoppingList(
        weekStartDate,
        status,
        items.stream().map(StoredShoppingListItem::item).toList(),
        notes,
        generatedAt);
  }
}
