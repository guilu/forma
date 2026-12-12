package dev.diegobarrioh.forma.adapter.persistence;

import dev.diegobarrioh.forma.application.MealLogRepository;
import dev.diegobarrioh.forma.application.StoredMealLogEntry;
import dev.diegobarrioh.forma.domain.KeyNutrientTotals;
import dev.diegobarrioh.forma.domain.MealLogEntry;
import dev.diegobarrioh.forma.domain.MealType;
import dev.diegobarrioh.forma.domain.NutritionTotals;
import java.math.BigDecimal;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/**
 * JDBC adapter that persists {@link MealLogEntry} rows to the {@code meal_log_entry} table
 * (FOR-127, migration V13; key-nutrient columns added by FOR-134, migration V17).
 *
 * <p>Plain JDBC via {@link JdbcTemplate} — no ORM (ADR-003), following {@link JdbcGoalRepository}'s
 * per-owner list-of-rows shape. Rows are ordered by {@code logged_at} so entries always come back
 * in the order they were logged, without reordering when corrected (spec FOR-127 edge case:
 * "Multiple entries same meal/day → all counted; never overwrite").
 *
 * <p><b>Key nutrients (FOR-134, V17).</b> {@link MealLogEntry#keyNutrients()} is a snapshot
 * computed once at logging time (from the FOR-30 catalog food, or the free entry's provided values)
 * and is persisted alongside the macro snapshot into the V17 {@code fiber_g}/{@code
 * sugars_g}/{@code sodium_mg}/{@code saturated_fat_g} columns, then read back by {@link
 * #ROW_MAPPER}. Each column is nullable: a nutrient a food genuinely lacks is stored and reloaded
 * as {@code null} ("unknown"), never fabricated as 0 — so the day-consumption read model's
 * documented null/partial-total rule holds against the real persisted rows. A change to the in-code
 * catalog never rewrites logged history, exactly as for the macro snapshot.
 */
@Repository
public class JdbcMealLogRepository implements MealLogRepository {

  private static final RowMapper<StoredMealLogEntry> ROW_MAPPER =
      (rs, rowNum) ->
          new StoredMealLogEntry(
              rs.getString("id"),
              new MealLogEntry(
                  rs.getObject("log_date", LocalDate.class),
                  MealType.valueOf(rs.getString("meal_type")),
                  rs.getString("name"),
                  rs.getString("food_item_id"),
                  new NutritionTotals(
                      rs.getInt("kcal"),
                      rs.getBigDecimal("protein_g").doubleValue(),
                      rs.getBigDecimal("carbs_g").doubleValue(),
                      rs.getBigDecimal("fat_g").doubleValue()),
                  new KeyNutrientTotals(
                      nullableDouble(rs, "fiber_g"),
                      nullableDouble(rs, "sugars_g"),
                      nullableInteger(rs, "sodium_mg"),
                      nullableDouble(rs, "saturated_fat_g")),
                  nullableUuid(rs, "nutrition_plan_meal_id"),
                  nullableInteger(rs, "quantity_g")));

  private final JdbcTemplate jdbcTemplate;

  public JdbcMealLogRepository(JdbcTemplate jdbcTemplate) {
    this.jdbcTemplate = jdbcTemplate;
  }

  @Override
  public List<StoredMealLogEntry> findByOwnerAndDate(UUID userId, LocalDate date) {
    return jdbcTemplate.query(
        "SELECT id, log_date, meal_type, food_item_id, name, kcal, protein_g, carbs_g, fat_g,"
            + " fiber_g, sugars_g, sodium_mg, saturated_fat_g, nutrition_plan_meal_id, quantity_g"
            + " FROM meal_log_entry WHERE user_id = ? AND log_date = ? ORDER BY logged_at, id",
        ROW_MAPPER,
        userId,
        Date.valueOf(date));
  }

  @Override
  public List<StoredMealLogEntry> findByOwnerAndDateRange(
      UUID userId, LocalDate fromInclusive, LocalDate toExclusive) {
    if (!fromInclusive.isBefore(toExclusive)) {
      return List.of();
    }
    return jdbcTemplate.query(
        "SELECT id, log_date, meal_type, food_item_id, name, kcal, protein_g, carbs_g, fat_g,"
            + " fiber_g, sugars_g, sodium_mg, saturated_fat_g, nutrition_plan_meal_id, quantity_g"
            + " FROM meal_log_entry"
            + " WHERE user_id = ? AND log_date >= ? AND log_date < ?"
            + " ORDER BY log_date, logged_at, id",
        ROW_MAPPER,
        userId,
        Date.valueOf(fromInclusive),
        Date.valueOf(toExclusive));
  }

  @Override
  public StoredMealLogEntry save(UUID userId, MealLogEntry entry) {
    UUID id = UUID.randomUUID();
    jdbcTemplate.update(
        "INSERT INTO meal_log_entry (meal_type, food_item_id, name, kcal, protein_g,"
            + " carbs_g, fat_g, fiber_g, sugars_g, sodium_mg, saturated_fat_g, quantity_g,"
            + " log_date, user_id, id, nutrition_plan_meal_id)"
            + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
        ps -> {
          bindEntry(ps, entry, userId, id);
          ps.setObject(16, entry.plannedMealId());
        });
    return new StoredMealLogEntry(id.toString(), entry);
  }

  @Override
  public boolean updateManual(UUID userId, UUID id, MealLogEntry entry) {
    return jdbcTemplate.update(
            "UPDATE meal_log_entry SET meal_type = ?, food_item_id = ?, name = ?, kcal = ?, protein_g = ?,"
                + " carbs_g = ?, fat_g = ?, fiber_g = ?, sugars_g = ?, sodium_mg = ?, saturated_fat_g = ?,"
                + " quantity_g = ? WHERE log_date = ? AND user_id = ? AND id = ?"
                + " AND nutrition_plan_meal_id IS NULL",
            ps -> bindEntry(ps, entry, userId, id))
        == 1;
  }

  @Override
  public boolean deleteManual(UUID userId, UUID id) {
    return jdbcTemplate.update(
            "DELETE FROM meal_log_entry WHERE user_id = ? AND id = ? AND nutrition_plan_meal_id IS NULL",
            userId,
            id)
        == 1;
  }

  @Override
  public Optional<StoredMealLogEntry> findByOwnerAndId(UUID userId, UUID id) {
    return jdbcTemplate
        .query(
            "SELECT id, log_date, meal_type, food_item_id, name, kcal, protein_g, carbs_g, fat_g,"
                + " fiber_g, sugars_g, sodium_mg, saturated_fat_g, nutrition_plan_meal_id, quantity_g"
                + " FROM meal_log_entry WHERE user_id = ? AND id = ?",
            ROW_MAPPER,
            userId,
            id)
        .stream()
        .findFirst();
  }

  @Override
  public boolean deleteByOwnerAndId(UUID userId, UUID id) {
    return jdbcTemplate.update(
            "DELETE FROM meal_log_entry WHERE user_id = ? AND id = ?", userId, id)
        == 1;
  }

  private static void bindEntry(
      java.sql.PreparedStatement ps, MealLogEntry entry, UUID userId, UUID id) throws SQLException {
    KeyNutrientTotals nutrients = entry.keyNutrients();
    ps.setString(1, entry.mealType().name());
    ps.setString(2, entry.foodItemId());
    ps.setString(3, entry.name());
    ps.setInt(4, entry.totals().calories());
    ps.setBigDecimal(5, BigDecimal.valueOf(entry.totals().proteinG()));
    ps.setBigDecimal(6, BigDecimal.valueOf(entry.totals().carbsG()));
    ps.setBigDecimal(7, BigDecimal.valueOf(entry.totals().fatG()));
    setNullableDouble(ps, 8, nutrients.fiberG());
    setNullableDouble(ps, 9, nutrients.sugarsG());
    setNullableInteger(ps, 10, nutrients.sodiumMg());
    setNullableDouble(ps, 11, nutrients.saturatedFatG());
    setNullableInteger(ps, 12, entry.quantityG());
    ps.setDate(13, Date.valueOf(entry.date()));
    ps.setObject(14, userId);
    ps.setObject(15, id);
  }

  @Override
  public void deleteByOwnerDateAndPlannedMeal(UUID userId, LocalDate date, UUID plannedMealId) {
    jdbcTemplate.update(
        "DELETE FROM meal_log_entry WHERE user_id = ? AND log_date = ?"
            + " AND nutrition_plan_meal_id = ?",
        userId,
        Date.valueOf(date),
        plannedMealId);
  }

  private static UUID nullableUuid(ResultSet rs, String column) throws SQLException {
    Object value = rs.getObject(column);
    return value == null ? null : UUID.fromString(value.toString());
  }

  private static Double nullableDouble(ResultSet rs, String column) throws SQLException {
    BigDecimal value = rs.getBigDecimal(column);
    return value == null ? null : value.doubleValue();
  }

  private static Integer nullableInteger(ResultSet rs, String column) throws SQLException {
    int value = rs.getInt(column);
    return rs.wasNull() ? null : value;
  }

  private static void setNullableDouble(java.sql.PreparedStatement ps, int index, Double value)
      throws SQLException {
    if (value == null) {
      ps.setNull(index, Types.NUMERIC);
    } else {
      ps.setBigDecimal(index, BigDecimal.valueOf(value));
    }
  }

  private static void setNullableInteger(java.sql.PreparedStatement ps, int index, Integer value)
      throws SQLException {
    if (value == null) {
      ps.setNull(index, Types.INTEGER);
    } else {
      ps.setInt(index, value);
    }
  }
}
