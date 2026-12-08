package dev.diegobarrioh.forma.adapter.persistence;

import dev.diegobarrioh.forma.application.ActiveShoppingList;
import dev.diegobarrioh.forma.application.ShoppingListRepository;
import dev.diegobarrioh.forma.application.StoredShoppingListItem;
import dev.diegobarrioh.forma.domain.ShoppingListItem;
import dev.diegobarrioh.forma.domain.ShoppingListStatus;
import dev.diegobarrioh.forma.domain.ShoppingUnit;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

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
      "id, product_id, quantity, estimated_cost_eur, checked, unit, servings";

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
                  readNullableInt(rs, "servings")));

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
   * Replaces the active list's items, moves {@code week_start_date} to the Monday of {@code
   * generatedAt}'s UTC week and stamps {@code generatedAt} (FOR-109): deletes the existing rows and
   * inserts fresh ones with newly generated ids, matching the "replaces items" requirement
   * (spec.md) rather than trying to diff/merge with the previous list.
   */
  @Override
  public Optional<ActiveShoppingList> regenerate(
      UUID userId, List<ShoppingListItem> items, Instant generatedAt) {
    // Sin lista activa se crea una, y ese es el arreglo. Antes se devolvía vacío, que el servicio
    // convertía en un 404: la cuenta no tenía lista, regenerar era la única forma de tenerla, y
    // regenerar exigía tener una. V23 borró las listas sembradas y nadie dejó una puerta para la
    // primera, así que la pantalla entera quedó fuera de alcance para siempre.
    UUID listId =
        findActiveListRow(userId)
            .map(list -> UUID.fromString(list.id()))
            .orElseGet(() -> createActiveList(userId, generatedAt));
    jdbcTemplate.update("DELETE FROM shopping_list_items WHERE shopping_list_id = ?", listId);
    for (ShoppingListItem item : items) {
      jdbcTemplate.update(
          "INSERT INTO shopping_list_items"
              + " (id, shopping_list_id, product_id, quantity, estimated_cost_eur, checked, unit,"
              + " servings)"
              + " VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
          UUID.randomUUID(),
          listId,
          item.productId(),
          item.quantity(),
          item.estimatedCostEur(),
          item.checked(),
          item.unit().name(),
          item.servings());
    }
    jdbcTemplate.update(
        "UPDATE shopping_lists SET week_start_date = ?, generated_at = ? WHERE id = ?",
        mondayOf(generatedAt),
        toOffsetDateTime(generatedAt),
        listId);
    return findActive(userId);
  }

  @Override
  public Optional<StoredShoppingListItem> updateQuantity(
      UUID userId, String itemId, int quantity, BigDecimal estimatedCostEur) {
    UUID itemUuid = UUID.fromString(itemId);
    int updated =
        jdbcTemplate.update(
            "UPDATE shopping_list_items SET quantity = ?, estimated_cost_eur = ? WHERE id = ?"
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

  /**
   * Crea la lista activa de la semana en curso.
   *
   * <p>La semana empieza el lunes, como el calendario de entrenamiento y como las listas sembradas
   * que esto sustituye: la fecha es lo que ordena las listas de una cuenta, así que dos criterios
   * distintos las mezclarían.
   */
  private UUID createActiveList(UUID userId, Instant generatedAt) {
    UUID listId = UUID.randomUUID();
    jdbcTemplate.update(
        "INSERT INTO shopping_lists (id, user_id, week_start_date, status, generated_at)"
            + " VALUES (?, ?, ?, 'ACTIVE', ?)",
        listId,
        userId,
        mondayOf(generatedAt),
        toOffsetDateTime(generatedAt));
    return listId;
  }

  private static LocalDate mondayOf(Instant moment) {
    return LocalDate.ofInstant(moment, ZoneOffset.UTC).with(DayOfWeek.MONDAY);
  }

  private Optional<ActiveList> findActiveListRow(UUID userId) {
    List<ActiveList> lists =
        jdbcTemplate.query(
            "SELECT id, week_start_date, status, notes, generated_at FROM shopping_lists"
                + " WHERE status = 'ACTIVE' AND user_id = ? ORDER BY week_start_date DESC",
            (rs, rowNum) ->
                new ActiveList(
                    rs.getString("id"),
                    rs.getObject("week_start_date", LocalDate.class),
                    ShoppingListStatus.valueOf(rs.getString("status")),
                    rs.getString("notes"),
                    rs.getObject("generated_at", OffsetDateTime.class)),
            userId);
    return lists.isEmpty() ? Optional.empty() : Optional.of(lists.get(0));
  }

  private ActiveShoppingList toActiveShoppingList(ActiveList list) {
    List<StoredShoppingListItem> items =
        jdbcTemplate.query(
            "SELECT "
                + ITEM_COLUMNS
                + " FROM shopping_list_items"
                + " WHERE shopping_list_id = ? ORDER BY id",
            ITEM_MAPPER,
            UUID.fromString(list.id()));
    return new ActiveShoppingList(
        list.id(),
        list.weekStartDate(),
        list.status(),
        list.notes(),
        items,
        list.generatedAt().toInstant());
  }

  private Optional<StoredShoppingListItem> findItemRow(UUID userId, UUID itemUuid) {
    try {
      return Optional.of(
          jdbcTemplate.queryForObject(
              "SELECT "
                  + ITEM_COLUMNS
                  + " FROM shopping_list_items WHERE id = ? AND shopping_list_id IN"
                  + " (SELECT id FROM shopping_lists WHERE user_id = ?)",
              ITEM_MAPPER,
              itemUuid,
              userId));
    } catch (EmptyResultDataAccessException ex) {
      return Optional.empty();
    }
  }

  private static OffsetDateTime toOffsetDateTime(Instant instant) {
    return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
  }

  private static Integer readNullableInt(ResultSet rs, String column) throws SQLException {
    int value = rs.getInt(column);
    return rs.wasNull() ? null : value;
  }

  /** Row of {@code shopping_lists} without its items. */
  private record ActiveList(
      String id,
      LocalDate weekStartDate,
      ShoppingListStatus status,
      String notes,
      OffsetDateTime generatedAt) {}
}
