package dev.diegobarrioh.forma.application;

import dev.diegobarrioh.forma.domain.ShoppingListSource;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Evalúa si la lista de la compra activa ha quedado desfasada respecto al plan activo y a la semana
 * en curso (issues #303 y #321).
 *
 * <p>Pura y sin dependencias de Spring (ADR-001): recibe la lista activa, los metadatos del plan
 * activo, el origen de semana resuelta para el caso de respaldo desde catálogo y la fecha actual.
 */
public final class ShoppingListStalenessPolicy {

  /**
   * Devuelve {@code true} cuando conviene regenerar {@code active}:
   *
   * <ul>
   *   <li>Lista de {@link ShoppingListSource#PLAN}: el plan ya no está activo, se activó otro, la
   *       lista pertenece a otra semana natural o el plan se modificó después de generarla.
   *   <li>Lista de {@link ShoppingListSource#CATALOG}: hay un plan activo modificado después de
   *       generar la lista o cuya semana actual aporta ingredientes con gramos positivos.
   * </ul>
   */
  public boolean isStale(
      UUID userId,
      ActiveShoppingList active,
      Optional<PlannedWeekSource.PlanInfo> activePlan,
      PlannedWeekSource plannedWeek,
      LocalDate today) {
    Objects.requireNonNull(active, "active must not be null");
    Objects.requireNonNull(activePlan, "activePlan must not be null");
    Objects.requireNonNull(plannedWeek, "plannedWeek must not be null");
    Objects.requireNonNull(today, "today must not be null");

    if (active.source() == ShoppingListSource.PLAN) {
      return isPlanListStale(active, activePlan, today);
    }
    return isCatalogListStale(userId, active, activePlan, plannedWeek, today);
  }

  private static boolean isPlanListStale(
      ActiveShoppingList active, Optional<PlannedWeekSource.PlanInfo> activePlan, LocalDate today) {
    if (activePlan.isEmpty()) {
      return true;
    }
    PlannedWeekSource.PlanInfo current = activePlan.get();
    if (!current.id().equals(active.sourcePlanId())) {
      return true;
    }
    // Una semana nueva pide otra compra aunque nadie haya tocado el plan: en un plan de varias
    // semanas los días son otros, y en uno que se repite la lista sigue fechada en la pasada.
    if (!active.weekStartDate().equals(today.with(DayOfWeek.MONDAY))) {
      return true;
    }
    return current.updatedAt() != null && current.updatedAt().isAfter(active.generatedAt());
  }

  private static boolean isCatalogListStale(
      UUID userId,
      ActiveShoppingList active,
      Optional<PlannedWeekSource.PlanInfo> activePlan,
      PlannedWeekSource plannedWeek,
      LocalDate today) {
    if (activePlan.isEmpty()) {
      return false;
    }
    PlannedWeekSource.PlanInfo current = activePlan.get();
    if (current.updatedAt() != null && current.updatedAt().isAfter(active.generatedAt())) {
      return true;
    }
    return plannedWeek
        .activePlanWeek(userId, today)
        .map(week -> hasFoodIngredients(week.days()))
        .orElse(false);
  }

  private static boolean hasFoodIngredients(List<ResolvedDay> days) {
    for (ResolvedDay day : days) {
      for (ResolvedMeal meal : day.meals()) {
        for (ResolvedItem item : meal.items()) {
          for (ResolvedItem.IngredientNeed need : item.ingredients()) {
            if (need.foodId() != null && need.grams() > 0) {
              return true;
            }
          }
        }
      }
    }
    return false;
  }
}
