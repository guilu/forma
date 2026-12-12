package dev.diegobarrioh.forma.application;

import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Puerto de lectura para resolver comidas del plan a sus líneas e ingredientes en gramos (issue
 * #325). Permite al lector del diario resolver comidas marcadas como hechas sin depender de la
 * implementación de {@link NutritionPlanReader}.
 */
@FunctionalInterface
public interface PlannedMealLookup {

  /**
   * Resuelve las comidas de {@code userId} cuyos ids figuran en {@code plannedMealIds} (estén en el
   * plan activo o en un plan ya completado). Las ausentes o ajenas simplemente no aparecen en el
   * mapa.
   */
  Map<UUID, ResolvedMeal> resolvePlannedMeals(UUID userId, Set<UUID> plannedMealIds);
}
