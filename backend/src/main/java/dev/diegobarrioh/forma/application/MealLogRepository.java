package dev.diegobarrioh.forma.application;

import dev.diegobarrioh.forma.domain.MealLogEntry;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Port for persisting and reading logged meal entries (FOR-127). Owned by the application/domain
 * side; adapters implement it (ADR-001). Every method is owner-scoped (ADR-002) — the caller always
 * supplies the owner id, the adapter never returns another owner's rows. The manual entry mutations
 * are scoped to entries without a planned meal.
 *
 * <p>{@code userId} is a real account id (FOR-145b-1, migration V27) — {@code
 * meal_log_entry.user_id UUID}, FK-referencing {@code users(id)}.
 */
public interface MealLogRepository {

  /**
   * {@code userId}'s logged entries for {@code date}, in the order they were logged. Empty when
   * nothing has been logged yet — never an error (spec FOR-127 edge case).
   */
  List<StoredMealLogEntry> findByOwnerAndDate(UUID userId, LocalDate date);

  /**
   * {@code userId}'s logged entries across {@code [fromInclusive, toExclusive)}, ordered by date
   * and log order (issue #325). Default iterates day by day over {@link #findByOwnerAndDate} so
   * test doubles keep working; {@code JdbcMealLogRepository} overrides with a single range query.
   */
  default List<StoredMealLogEntry> findByOwnerAndDateRange(
      UUID userId, LocalDate fromInclusive, LocalDate toExclusive) {
    List<StoredMealLogEntry> out = new java.util.ArrayList<>();
    for (LocalDate day = fromInclusive; day.isBefore(toExclusive); day = day.plusDays(1)) {
      out.addAll(findByOwnerAndDate(userId, day));
    }
    return out;
  }

  /** Persists a new entry for {@code userId}, generating and returning its id. */
  StoredMealLogEntry save(UUID userId, MealLogEntry entry);

  boolean updateManual(UUID userId, UUID id, MealLogEntry entry);

  boolean deleteManual(UUID userId, UUID id);

  default Optional<StoredMealLogEntry> findByOwnerAndId(UUID userId, UUID id) {
    return Optional.empty();
  }

  default boolean deleteByOwnerAndId(UUID userId, UUID id) {
    return false;
  }

  void deleteByOwnerDateAndPlannedMeal(UUID userId, LocalDate date, UUID plannedMealId);
}
