package dev.diegobarrioh.forma.application;

import dev.diegobarrioh.forma.domain.PantryItem;
import dev.diegobarrioh.forma.domain.ShoppingListSource;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Evalúa si la lista de la compra activa ha quedado desfasada respecto al plan activo, a la semana
 * en curso y al catálogo usado al generarla (issues #303, #321 y #322).
 *
 * <p>Pura y sin dependencias de Spring (ADR-001): recibe la lista activa, los metadatos del plan
 * activo, el origen de semana resuelta, la fecha actual y el contexto perezoso de catálogo para
 * recalcular la huella solo cuando la lista ya superó las comprobaciones rápidas de plan, semana y
 * fecha.
 */
public final class ShoppingListStalenessPolicy {

  /**
   * Contexto perezoso para recalcular la huella de plan + catálogo en {@link
   * ShoppingListSource#PLAN} cuando la lista lleva huella persistida (issue #322).
   *
   * <p>Los proveedores perezosos evitan cargar catálogo de alimentos o despensa cuando el desfase
   * ya quedó decidido por cambio de plan, cambio de semana, edición del plan o ausencia de huella.
   */
  public record CatalogCheck(
      ShoppingListPlanBuilder planBuilder,
      Supplier<ShoppingListPlanBuilder.Catalog> catalog,
      Supplier<Map<String, PantryItem>> pantryByFood) {

    public CatalogCheck {
      Objects.requireNonNull(planBuilder, "planBuilder must not be null");
      Objects.requireNonNull(catalog, "catalog must not be null");
      Objects.requireNonNull(pantryByFood, "pantryByFood must not be null");
    }
  }

  /**
   * Sobrecarga sin comprobación de huella de catálogo, útil para comprobaciones que solo evalúan
   * plan, semana y fecha de modificación.
   */
  public boolean isStale(
      UUID userId,
      ActiveShoppingList active,
      Optional<PlannedWeekSource.PlanInfo> activePlan,
      PlannedWeekSource plannedWeek,
      LocalDate today) {
    return isStale(userId, active, activePlan, plannedWeek, today, null);
  }

  /**
   * Devuelve {@code true} cuando conviene regenerar {@code active}:
   *
   * <ul>
   *   <li>Lista de {@link ShoppingListSource#PLAN}: el plan ya no está activo, se activó otro, la
   *       lista pertenece a otra semana natural, el plan se modificó después de generarla o —si la
   *       lista guarda huella de catálogo y se aporta {@code catalogCheck}— los datos actuales de
   *       plan + catálogo producen una huella distinta. Las listas existentes sin huella no se
   *       marcan como desfasadas por no tenerla.
   *   <li>Lista de {@link ShoppingListSource#CATALOG}: hay un plan activo modificado después de
   *       generar la lista o cuya semana actual aporta ingredientes con gramos positivos.
   * </ul>
   */
  public boolean isStale(
      UUID userId,
      ActiveShoppingList active,
      Optional<PlannedWeekSource.PlanInfo> activePlan,
      PlannedWeekSource plannedWeek,
      LocalDate today,
      CatalogCheck catalogCheck) {
    Objects.requireNonNull(active, "active must not be null");
    Objects.requireNonNull(activePlan, "activePlan must not be null");
    Objects.requireNonNull(plannedWeek, "plannedWeek must not be null");
    Objects.requireNonNull(today, "today must not be null");

    if (active.source() == ShoppingListSource.PLAN) {
      return isPlanListStale(userId, active, activePlan, plannedWeek, today, catalogCheck);
    }
    return isCatalogListStale(userId, active, activePlan, plannedWeek, today);
  }

  private static boolean isPlanListStale(
      UUID userId,
      ActiveShoppingList active,
      Optional<PlannedWeekSource.PlanInfo> activePlan,
      PlannedWeekSource plannedWeek,
      LocalDate today,
      CatalogCheck catalogCheck) {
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
    if (current.updatedAt() != null && current.updatedAt().isAfter(active.generatedAt())) {
      return true;
    }
    if (active.catalogFingerprint() == null || catalogCheck == null) {
      return false;
    }
    Optional<String> currentFingerprint =
        plannedWeek
            .activePlanWeek(userId, today)
            .flatMap(
                week ->
                    catalogCheck
                        .planBuilder()
                        .fingerprint(
                            week.days(),
                            catalogCheck.catalog().get(),
                            catalogCheck.pantryByFood().get(),
                            active.weekStartDate()));
    return !currentFingerprint.map(active.catalogFingerprint()::equals).orElse(false);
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
