package dev.diegobarrioh.forma.application;

import dev.diegobarrioh.forma.domain.DiaryFoodConsumption;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Puerto de solo lectura para consultar el consumo real de alimentos registrado en el diario de
 * comidas durante un periodo (issue #325).
 *
 * <p>Desacopla {@link PantryWeekCloser} de {@code meal_log_entry} y de la resolución de comidas del
 * plan: la despensa solo necesita saber qué días tuvieron registros de comida (el agua no cuenta) y
 * cuántos gramos de cada alimento del catálogo se consumieron.
 */
@FunctionalInterface
public interface DiaryFoodConsumptionSource {

  DiaryFoodConsumptionSource EMPTY =
      (userId, fromInclusive, toExclusive) -> DiaryFoodConsumption.EMPTY;

  /**
   * Devuelve el consumo real de {@code userId} en {@code [fromInclusive, toExclusive)}, o {@link
   * DiaryFoodConsumption#EMPTY} si no hay ningún registro de comida en el rango.
   */
  DiaryFoodConsumption consumptionBetween(
      UUID userId, LocalDate fromInclusive, LocalDate toExclusive);
}
