package dev.diegobarrioh.forma.adapter.persistence;

import dev.diegobarrioh.forma.application.PantryRepository;
import dev.diegobarrioh.forma.application.StoredPantryItem;
import dev.diegobarrioh.forma.domain.PantryConsumptionSource;
import dev.diegobarrioh.forma.domain.PantryItem;
import dev.diegobarrioh.forma.domain.PantryItemSource;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/**
 * JDBC adapter for {@code pantry_item} (issue #307). Uses portable update-then-insert rather than
 * vendor-specific {@code ON CONFLICT}/{@code MERGE}, mirroring {@link
 * JdbcTrainingSetLogRepository}, so it runs identically on H2 and PostgreSQL 17.
 */
@Repository
public class JdbcPantryRepository implements PantryRepository {

  private static final String COLUMNS =
      "id, food_id, grams, added_on, expires_on, source, consumption_source, updated_at";

  private static final RowMapper<StoredPantryItem> ROW_MAPPER =
      (rs, rowNum) -> {
        String consumptionSource = rs.getString("consumption_source");
        return new StoredPantryItem(
            rs.getString("id"),
            new PantryItem(
                rs.getString("food_id"),
                rs.getBigDecimal("grams"),
                rs.getObject("added_on", LocalDate.class),
                rs.getObject("expires_on", LocalDate.class),
                PantryItemSource.valueOf(rs.getString("source")),
                consumptionSource == null
                    ? null
                    : PantryConsumptionSource.valueOf(consumptionSource)),
            rs.getObject("updated_at", OffsetDateTime.class).toInstant());
      };

  private final JdbcTemplate jdbcTemplate;

  public JdbcPantryRepository(JdbcTemplate jdbcTemplate) {
    this.jdbcTemplate = jdbcTemplate;
  }

  @Override
  public List<StoredPantryItem> findAllByOwner(UUID userId) {
    return jdbcTemplate.query(
        "SELECT " + COLUMNS + " FROM pantry_item WHERE user_id = ? ORDER BY food_id",
        ROW_MAPPER,
        userId);
  }

  @Override
  public Optional<StoredPantryItem> findByOwnerAndFood(UUID userId, String foodId) {
    List<StoredPantryItem> rows =
        jdbcTemplate.query(
            "SELECT " + COLUMNS + " FROM pantry_item WHERE user_id = ? AND food_id = ?",
            ROW_MAPPER,
            userId,
            foodId);
    return rows.stream().findFirst();
  }

  @Override
  public StoredPantryItem upsert(UUID userId, PantryItem item, Instant updatedAt) {
    OffsetDateTime stamped = OffsetDateTime.ofInstant(updatedAt, ZoneOffset.UTC);
    String consumptionSource =
        item.consumptionSource() == null ? null : item.consumptionSource().name();
    int updated =
        jdbcTemplate.update(
            "UPDATE pantry_item SET grams = ?, added_on = ?, expires_on = ?, source = ?,"
                + " consumption_source = ?, updated_at = ? WHERE user_id = ? AND food_id = ?",
            item.grams(),
            item.addedOn(),
            item.expiresOn(),
            item.source().name(),
            consumptionSource,
            stamped,
            userId,
            item.foodId());
    if (updated == 0) {
      UUID id = UUID.randomUUID();
      jdbcTemplate.update(
          "INSERT INTO pantry_item"
              + " (id, user_id, food_id, grams, added_on, expires_on, source, consumption_source,"
              + " updated_at)"
              + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
          id,
          userId,
          item.foodId(),
          item.grams(),
          item.addedOn(),
          item.expiresOn(),
          item.source().name(),
          consumptionSource,
          stamped);
      return new StoredPantryItem(id.toString(), item, updatedAt);
    }
    return findByOwnerAndFood(userId, item.foodId()).orElseThrow();
  }

  @Override
  public boolean deleteByOwnerAndFood(UUID userId, String foodId) {
    return jdbcTemplate.update(
            "DELETE FROM pantry_item WHERE user_id = ? AND food_id = ?", userId, foodId)
        > 0;
  }
}
