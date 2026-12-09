package dev.diegobarrioh.forma.application;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * La semana del plan que alguien sigue, para quien la necesita entera.
 *
 * <p>Un puerto y no la clase que lo cumple, como {@link PlannedDaySource}: la lista de la compra
 * necesita saber qué se come en los siete días y detectar si el plan activo cambió desde que se
 * generó la lista, no cómo se resuelve un plan contra el catálogo.
 */
public interface PlannedWeekSource {

  /**
   * El plan activo de la cuenta junto con los días de la semana natural que contiene {@code date},
   * resueltos. Vacío cuando no sigue ningún plan. Si sigue uno pero {@code date} cae fuera de las
   * semanas representadas por el plan, se devuelve igualmente con {@code days} vacío.
   */
  Optional<ActivePlanWeek> activePlanWeek(UUID userId, LocalDate date);

  /**
   * Metadatos mínimos del plan activo de la cuenta, para comprobar si la lista quedó desfasada sin
   * tener que resolver todos los días contra el catálogo de alimentos.
   */
  default Optional<PlanInfo> activePlanInfo(UUID userId) {
    return Optional.empty();
  }

  /**
   * Metadatos mínimos de un plan concreto de la cuenta (esté activo o no), para mostrar el nombre
   * del plan del que salió una lista aunque después se haya activado otro.
   */
  default Optional<PlanInfo> planInfo(UUID userId, UUID planId) {
    return Optional.empty();
  }

  /** Identidad y fecha de última modificación de un plan nutricional. */
  record PlanInfo(UUID id, String name, Instant updatedAt) {}

  /** Plan activo y sus días resueltos para una fecha dada. */
  record ActivePlanWeek(PlanInfo plan, List<ResolvedDay> days) {}
}
