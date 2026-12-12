package dev.diegobarrioh.forma.adapter.persistence;

import dev.diegobarrioh.forma.application.ActiveShoppingList;
import dev.diegobarrioh.forma.application.ShoppingListRepository;
import dev.diegobarrioh.forma.application.StoredShoppingListItem;
import dev.diegobarrioh.forma.domain.MealType;
import dev.diegobarrioh.forma.domain.ShoppingListItem;
import dev.diegobarrioh.forma.domain.ShoppingListItemOrigin;
import dev.diegobarrioh.forma.domain.ShoppingListItemUse;
import dev.diegobarrioh.forma.domain.ShoppingListSource;
import dev.diegobarrioh.forma.domain.ShoppingListStatus;
import dev.diegobarrioh.forma.domain.ShoppingListUncoveredItem;
import dev.diegobarrioh.forma.domain.ShoppingListUncoveredReason;
import dev.diegobarrioh.forma.domain.ShoppingUnit;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/**
 * JDBC adapter reading the weekly shopping list and persisting item checked state (FOR-39), plus
 * the FOR-109 write commands: rebuilding the list's items on regenerate and editing an item's
 * quantity.
 *
 * <p>Plain JDBC via {@link JdbcTemplate} (no ORM, like FOR-16). The active list is the single row
 * with {@code status = 'ACTIVE'}; its items are read separately and combined. Reads the FOR-108
 * {@code unit}/{@code servings}/{@code generated_at} columns added by migration V9.
 *
 * <p>Real multi-user auth (FOR-145c, ADR-012, migration V33): {@code shopping_lists} carries a real
 * {@code user_id UUID} column, closing this "gap table"'s zero owner-scoping. {@code
 * shopping_list_items} has no {@code user_id} of its own — every item statement scopes through its
 * owning list via a {@code shopping_list_id IN (SELECT id FROM shopping_lists WHERE user_id = ?)}
 * join, per the design's "child tables scoped via parent" default.
 */
@Repository
public class JdbcShoppingListRepository implements ShoppingListRepository {

  private static final String ITEM_COLUMNS =
      "id, product_id, quantity, estimated_cost_eur, checked, unit, servings, quantity_calculated,"
          + " food_id, pantry_deducted_grams, origin, custom_name, uncovered_text";

  private static final RowMapper<StoredShoppingListItem> ITEM_MAPPER =
      (rs, rowNum) ->
          new StoredShoppingListItem(
              rs.getString("id"),
              new ShoppingListItem(
                  rs.getString("product_id"),
                  rs.getInt("quantity"),
                  rs.getBigDecimal("estimated_cost_eur"),
                  rs.getBoolean("checked"),
                  ShoppingUnit.valueOf(rs.getString("unit")),
                  readNullableInt(rs, "servings"),
                  List.of(),
                  rs.getBoolean("quantity_calculated"),
                  rs.getString("food_id"),
                  rs.getBigDecimal("pantry_deducted_grams"),
                  ShoppingListItemOrigin.valueOf(rs.getString("origin")),
                  rs.getString("custom_name"),
                  rs.getString("uncovered_text")));

  private final JdbcTemplate jdbcTemplate;

  public JdbcShoppingListRepository(JdbcTemplate jdbcTemplate) {
    this.jdbcTemplate = jdbcTemplate;
  }

  @Override
  public Optional<ActiveShoppingList> findActive(UUID userId) {
    Optional<ActiveList> activeList = findActiveListRow(userId);
    if (activeList.isEmpty()) {
      return Optional.empty();
    }
    return Optional.of(toActiveShoppingList(activeList.get()));
  }

  @Override
  public Optional<StoredShoppingListItem> setChecked(UUID userId, String itemId, boolean checked) {
    UUID itemUuid = UUID.fromString(itemId);
    int updated =
        jdbcTemplate.update(
            "UPDATE shopping_list_items SET checked = ? WHERE id = ? AND shopping_list_id IN"
                + " (SELECT id FROM shopping_lists WHERE user_id = ?)",
            checked,
            itemUuid,
            userId);
    if (updated == 0) {
      return Optional.empty();
    }
    return findItemRow(userId, itemUuid);
  }

  /**
   * Replaces the active list's items and uncovered plan entries, and stamps {@code
   * week_start_date}, {@code generated_at}, {@code source} and {@code source_plan_id}: deletes the
   * existing rows and inserts fresh ones with newly generated ids, matching the "replaces items"
   * requirement (spec.md) rather than trying to diff/merge with the previous list.
   */
  @Override
  @Transactional
  public Optional<ActiveShoppingList> regenerate(
      UUID userId,
      List<ShoppingListItem> items,
      LocalDate weekStartDate,
      Instant generatedAt,
      ShoppingListSource source,
      UUID sourcePlanId,
      List<ShoppingListUncoveredItem> uncovered,
      String catalogFingerprint) {
    // Sin lista activa se crea una, y ese es el arreglo. Antes se devolvía vacío, que el servicio
    // convertía en un 404: la cuenta no tenía lista, regenerar era la única forma de tenerla, y
    // regenerar exigía tener una. V23 borró las listas sembradas y nadie dejó una puerta para la
    // primera, así que la pantalla entera quedó fuera de alcance para siempre.
    UUID listId =
        findActiveListRow(userId)
            .map(list -> UUID.fromString(list.id()))
            .orElseGet(
                () ->
                    createActiveList(
                        userId,
                        weekStartDate,
                        generatedAt,
                        source,
                        sourcePlanId,
                        catalogFingerprint));
    jdbcTemplate.update("DELETE FROM shopping_list_items WHERE shopping_list_id = ?", listId);
    jdbcTemplate.update("DELETE FROM shopping_list_uncovered WHERE shopping_list_id = ?", listId);
    for (ShoppingListItem item : items) {
      insertItem(listId, item);
    }
    insertUncovered(listId, uncovered == null ? List.of() : uncovered);
    jdbcTemplate.update(
        "UPDATE shopping_lists SET week_start_date = ?, generated_at = ?, source = ?,"
            + " source_plan_id = ?, catalog_fingerprint = ? WHERE id = ?",
        weekStartDate,
        toOffsetDateTime(generatedAt),
        source.name(),
        sourcePlanId,
        catalogFingerprint,
        listId);
    return findActive(userId);
  }

  @Override
  public Optional<StoredShoppingListItem> updateQuantity(
      UUID userId, String itemId, int quantity, BigDecimal estimatedCostEur) {
    UUID itemUuid = UUID.fromString(itemId);
    int updated =
        jdbcTemplate.update(
            "UPDATE shopping_list_items SET quantity = ?, estimated_cost_eur = ?,"
                + " quantity_calculated = TRUE WHERE id = ?"
                + " AND shopping_list_id IN (SELECT id FROM shopping_lists WHERE user_id = ?)",
            quantity,
            estimatedCostEur,
            itemUuid,
            userId);
    if (updated == 0) {
      return Optional.empty();
    }
    return findItemRow(userId, itemUuid);
  }

  @Override
  public Optional<StoredShoppingListItem> findItem(UUID userId, String itemId) {
    return findItemRow(userId, UUID.fromString(itemId));
  }

  @Override
  public boolean deleteItem(UUID userId, String itemId) {
    UUID itemUuid = UUID.fromString(itemId);
    int deleted =
        jdbcTemplate.update(
            "DELETE FROM shopping_list_items WHERE id = ? AND shopping_list_id IN"
                + " (SELECT id FROM shopping_lists WHERE user_id = ?)",
            itemUuid,
            userId);
    return deleted > 0;
  }

  @Override
  @Transactional
  public StoredShoppingListItem addItem(
      UUID userId, ShoppingListItem item, LocalDate weekStartDate, Instant now) {
    UUID listId =
        findActiveListRow(userId)
            .map(list -> UUID.fromString(list.id()))
            .orElseGet(
                () ->
                    createActiveList(
                        userId, weekStartDate, now, ShoppingListSource.CATALOG, null, null));
    UUID itemId = insertItem(listId, item);
    return findItemRow(userId, itemId).orElseThrow();
  }

  private UUID insertItem(UUID listId, ShoppingListItem item) {
    UUID itemId = UUID.randomUUID();
    jdbcTemplate.update(
        "INSERT INTO shopping_list_items"
            + " (id, shopping_list_id, product_id, quantity, estimated_cost_eur, checked, unit,"
            + " servings, quantity_calculated, food_id, pantry_deducted_grams, origin,"
            + " custom_name, uncovered_text)"
            + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
        itemId,
        listId,
        item.productId(),
        item.quantity(),
        item.estimatedCostEur(),
        item.checked(),
        item.unit().name(),
        item.servings(),
        item.quantityCalculated(),
        item.foodId(),
        item.pantryDeductedGrams(),
        item.origin().name(),
        item.customName(),
        item.uncoveredText());
    insertItemUses(itemId, item.uses());
    return itemId;
  }

  /**
   * Crea la lista activa para la semana que le indica el servicio.
   *
   * <p>La fecha ya viene calculada con el mismo {@code Clock} que eligió los días del plan, así que
   * no se vuelve a derivar aquí con otra zona horaria.
   */
  private UUID createActiveList(
      UUID userId,
      LocalDate weekStartDate,
      Instant generatedAt,
      ShoppingListSource source,
      UUID sourcePlanId,
      String catalogFingerprint) {
    UUID listId = UUID.randomUUID();
    jdbcTemplate.update(
        "INSERT INTO shopping_lists"
            + " (id, user_id, week_start_date, status, generated_at, source, source_plan_id,"
            + " catalog_fingerprint)"
            + " VALUES (?, ?, ?, 'ACTIVE', ?, ?, ?, ?)",
        listId,
        userId,
        weekStartDate,
        toOffsetDateTime(generatedAt),
        source.name(),
        sourcePlanId,
        catalogFingerprint);
    return listId;
  }

  private Optional<ActiveList> findActiveListRow(UUID userId) {
    List<ActiveList> lists =
        jdbcTemplate.query(
            "SELECT id, week_start_date, status, notes, generated_at, source, source_plan_id,"
                + " catalog_fingerprint"
                + " FROM shopping_lists"
                + " WHERE status = 'ACTIVE' AND user_id = ? ORDER BY week_start_date DESC",
            (rs, rowNum) ->
                new ActiveList(
                    rs.getString("id"),
                    rs.getObject("week_start_date", LocalDate.class),
                    ShoppingListStatus.valueOf(rs.getString("status")),
                    rs.getString("notes"),
                    rs.getObject("generated_at", OffsetDateTime.class),
                    ShoppingListSource.valueOf(rs.getString("source")),
                    readNullableUuid(rs, "source_plan_id"),
                    rs.getString("catalog_fingerprint")),
            userId);
    return lists.isEmpty() ? Optional.empty() : Optional.of(lists.get(0));
  }

  private ActiveShoppingList toActiveShoppingList(ActiveList list) {
    UUID listUuid = UUID.fromString(list.id());
    List<StoredShoppingListItem> rawItems =
        jdbcTemplate.query(
            "SELECT "
                + ITEM_COLUMNS
                + " FROM shopping_list_items"
                + " WHERE shopping_list_id = ? ORDER BY id",
            ITEM_MAPPER,
            listUuid);
    Map<String, List<ShoppingListItemUse>> usesByItem = findUsesByList(listUuid);
    List<StoredShoppingListItem> items =
        rawItems.stream()
            .map(stored -> withUses(stored, usesByItem.getOrDefault(stored.id(), List.of())))
            .toList();
    List<ShoppingListUncoveredItem> uncovered =
        list.source() == ShoppingListSource.PLAN ? findUncoveredByList(listUuid) : List.of();
    return new ActiveShoppingList(
        list.id(),
        list.weekStartDate(),
        list.status(),
        list.notes(),
        items,
        list.generatedAt().toInstant(),
        list.source(),
        list.sourcePlanId(),
        uncovered,
        list.catalogFingerprint());
  }

  private Optional<StoredShoppingListItem> findItemRow(UUID userId, UUID itemUuid) {
    try {
      StoredShoppingListItem raw =
          jdbcTemplate.queryForObject(
              "SELECT "
                  + ITEM_COLUMNS
                  + " FROM shopping_list_items WHERE id = ? AND shopping_list_id IN"
                  + " (SELECT id FROM shopping_lists WHERE user_id = ?)",
              ITEM_MAPPER,
              itemUuid,
              userId);
      if (raw == null) {
        return Optional.empty();
      }
      return Optional.of(withUses(raw, findUsesForItem(itemUuid)));
    } catch (EmptyResultDataAccessException ex) {
      return Optional.empty();
    }
  }

  private void insertItemUses(UUID itemId, List<ShoppingListItemUse> uses) {
    for (int sortOrder = 0; sortOrder < uses.size(); sortOrder++) {
      ShoppingListItemUse use = uses.get(sortOrder);
      jdbcTemplate.update(
          "INSERT INTO shopping_list_item_use"
              + " (id, shopping_list_item_id, day_of_week, meal_type, meal_name, dish_name, grams,"
              + " sort_order)"
              + " VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
          UUID.randomUUID(),
          itemId,
          use.dayOfWeek().getValue(),
          use.mealType().name(),
          use.mealName(),
          use.dishName(),
          use.grams(),
          sortOrder);
    }
  }

  private Map<String, List<ShoppingListItemUse>> findUsesByList(UUID listId) {
    Map<String, List<ShoppingListItemUse>> usesByItem = new LinkedHashMap<>();
    jdbcTemplate.query(
        "SELECT u.shopping_list_item_id, u.day_of_week, u.meal_type, u.meal_name, u.dish_name,"
            + " u.grams"
            + " FROM shopping_list_item_use u"
            + " JOIN shopping_list_items i ON i.id = u.shopping_list_item_id"
            + " WHERE i.shopping_list_id = ?"
            + " ORDER BY u.shopping_list_item_id, u.sort_order, u.day_of_week, u.id",
        rs -> {
          String itemId = rs.getString("shopping_list_item_id");
          usesByItem.computeIfAbsent(itemId, key -> new ArrayList<>()).add(mapUse(rs));
        },
        listId);
    return usesByItem;
  }

  private List<ShoppingListItemUse> findUsesForItem(UUID itemId) {
    return jdbcTemplate.query(
        "SELECT day_of_week, meal_type, meal_name, dish_name, grams"
            + " FROM shopping_list_item_use"
            + " WHERE shopping_list_item_id = ?"
            + " ORDER BY sort_order, day_of_week, id",
        (rs, rowNum) -> mapUse(rs),
        itemId);
  }

  private static ShoppingListItemUse mapUse(ResultSet rs) throws SQLException {
    return new ShoppingListItemUse(
        DayOfWeek.of(rs.getInt("day_of_week")),
        MealType.valueOf(rs.getString("meal_type")),
        rs.getString("meal_name"),
        rs.getString("dish_name"),
        rs.getBigDecimal("grams"));
  }

  private void insertUncovered(UUID listId, List<ShoppingListUncoveredItem> uncovered) {
    for (int sortOrder = 0; sortOrder < uncovered.size(); sortOrder++) {
      ShoppingListUncoveredItem entry = uncovered.get(sortOrder);
      jdbcTemplate.update(
          "INSERT INTO shopping_list_uncovered"
              + " (id, shopping_list_id, day_of_week, meal_type, meal_name, reason, detail,"
              + " sort_order)"
              + " VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
          UUID.randomUUID(),
          listId,
          entry.dayOfWeek().getValue(),
          entry.mealType().name(),
          entry.mealName(),
          entry.reason().name(),
          entry.text(),
          sortOrder);
    }
  }

  private List<ShoppingListUncoveredItem> findUncoveredByList(UUID listId) {
    return jdbcTemplate.query(
        "SELECT day_of_week, meal_type, meal_name, reason, detail"
            + " FROM shopping_list_uncovered"
            + " WHERE shopping_list_id = ?"
            + " ORDER BY sort_order, day_of_week, id",
        (rs, rowNum) ->
            new ShoppingListUncoveredItem(
                DayOfWeek.of(rs.getInt("day_of_week")),
                MealType.valueOf(rs.getString("meal_type")),
                rs.getString("meal_name"),
                ShoppingListUncoveredReason.valueOf(rs.getString("reason")),
                rs.getString("detail")),
        listId);
  }

  private static StoredShoppingListItem withUses(
      StoredShoppingListItem stored, List<ShoppingListItemUse> uses) {
    ShoppingListItem item = stored.item();
    return new StoredShoppingListItem(
        stored.id(),
        new ShoppingListItem(
            item.productId(),
            item.quantity(),
            item.estimatedCostEur(),
            item.checked(),
            item.unit(),
            item.servings(),
            uses,
            item.quantityCalculated(),
            item.foodId(),
            item.pantryDeductedGrams(),
            item.origin(),
            item.customName(),
            item.uncoveredText()));
  }

  private static OffsetDateTime toOffsetDateTime(Instant instant) {
    return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
  }

  private static Integer readNullableInt(ResultSet rs, String column) throws SQLException {
    int value = rs.getInt(column);
    return rs.wasNull() ? null : value;
  }

  private static UUID readNullableUuid(ResultSet rs, String column) throws SQLException {
    Object value = rs.getObject(column);
    return value == null ? null : UUID.fromString(value.toString());
  }

  /** Row of {@code shopping_lists} without its items. */
  private record ActiveList(
      String id,
      LocalDate weekStartDate,
      ShoppingListStatus status,
      String notes,
      OffsetDateTime generatedAt,
      ShoppingListSource source,
      UUID sourcePlanId,
      String catalogFingerprint) {}
}
