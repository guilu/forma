package dev.diegobarrioh.forma.application;

import dev.diegobarrioh.forma.domain.DiaryFoodConsumption;
import dev.diegobarrioh.forma.domain.MealLogEntry;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Implementación de {@link DiaryFoodConsumptionSource} respaldada por el diario de comidas ({@link
 * MealLogRepository}) y el lector de comidas planificadas ({@link PlannedMealLookup}, issue #325).
 *
 * <p>Reglas aplicadas por fecha:
 *
 * <ul>
 *   <li>Un día tiene registros si existe al menos una fila en {@code meal_log_entry} para esa fecha
 *       (incluida una entrada libre sin {@code food_item_id}; la hidratación de {@code
 *       water_intake_entry} nunca cuenta).
 *   <li>Una comida del plan marcada como hecha ({@code nutrition_plan_meal_id != null}) consume los
 *       gramos resueltos de todas sus líneas e ingredientes de recetas, deduplicada por {@code
 *       (fecha, plannedMealId)} para no contar dos veces si hubiese varias filas apuntando a la
 *       misma comida en el mismo día.
 *   <li>Un registro fuera del plan ({@code nutrition_plan_meal_id == null}) con {@code
 *       food_item_id} y {@code quantity_g > 0} consume esos gramos de ese alimento.
 * </ul>
 */
@Component
public class MealLogFoodConsumptionReader implements DiaryFoodConsumptionSource {

  private final MealLogRepository mealLogRepository;
  private final PlannedMealLookup plannedMealLookup;

  public MealLogFoodConsumptionReader(
      MealLogRepository mealLogRepository, PlannedMealLookup plannedMealLookup) {
    this.mealLogRepository =
        Objects.requireNonNull(mealLogRepository, "mealLogRepository must not be null");
    this.plannedMealLookup =
        Objects.requireNonNull(plannedMealLookup, "plannedMealLookup must not be null");
  }

  @Override
  public DiaryFoodConsumption consumptionBetween(
      UUID userId, LocalDate fromInclusive, LocalDate toExclusive) {
    if (userId == null
        || fromInclusive == null
        || toExclusive == null
        || !fromInclusive.isBefore(toExclusive)) {
      return DiaryFoodConsumption.EMPTY;
    }

    List<StoredMealLogEntry> entries =
        mealLogRepository.findByOwnerAndDateRange(userId, fromInclusive, toExclusive);
    if (entries.isEmpty()) {
      return DiaryFoodConsumption.EMPTY;
    }

    Set<UUID> plannedMealIds = new HashSet<>();
    for (StoredMealLogEntry stored : entries) {
      UUID plannedMealId = stored.entry().plannedMealId();
      if (plannedMealId != null) {
        plannedMealIds.add(plannedMealId);
      }
    }

    Map<UUID, ResolvedMeal> resolvedPlannedMeals =
        plannedMealIds.isEmpty()
            ? Map.of()
            : plannedMealLookup.resolvePlannedMeals(userId, plannedMealIds);

    DiaryFoodConsumption.Builder builder = DiaryFoodConsumption.builder();
    Map<LocalDate, Set<UUID>> countedPlannedMealsByDate = new HashMap<>();

    for (StoredMealLogEntry stored : entries) {
      MealLogEntry entry = stored.entry();
      LocalDate date = entry.date();
      builder.recordLoggedDate(date);

      UUID plannedMealId = entry.plannedMealId();
      if (plannedMealId != null) {
        Set<UUID> countedForDay =
            countedPlannedMealsByDate.computeIfAbsent(date, key -> new HashSet<>());
        if (countedForDay.add(plannedMealId)) {
          addPlannedMealIngredients(builder, date, resolvedPlannedMeals.get(plannedMealId));
        }
        continue;
      }

      if (entry.foodItemId() != null && entry.quantityG() != null && entry.quantityG() > 0) {
        builder.addConsumption(
            date,
            entry.foodItemId(),
            BigDecimal.valueOf(entry.quantityG()).setScale(1, RoundingMode.HALF_UP));
      }
    }

    return builder.build();
  }

  private static void addPlannedMealIngredients(
      DiaryFoodConsumption.Builder builder, LocalDate date, ResolvedMeal meal) {
    if (meal == null) {
      return;
    }
    for (ResolvedItem item : meal.items()) {
      if (item.unresolved() != null && !item.unresolved().isBlank()) {
        continue;
      }
      for (ResolvedItem.IngredientNeed need : item.ingredients()) {
        if (need.foodId() != null && need.grams() > 0) {
          BigDecimal grams = BigDecimal.valueOf(need.grams()).setScale(1, RoundingMode.HALF_UP);
          if (grams.signum() > 0) {
            builder.addConsumption(date, need.foodId(), grams);
          }
        }
      }
    }
  }
}
