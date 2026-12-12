package dev.diegobarrioh.forma.domain;

/**
 * Origen del consumo descontado al calcular una existencia automática de despensa al cerrar la
 * semana anterior (issue #325):
 *
 * <ul>
 *   <li>{@link #DIARY}: calculado exclusivamente a partir del diario de comidas.
 *   <li>{@link #PLAN}: calculado a partir del plan nutricional (sin días con registros aplicables).
 *   <li>{@link #MIXED}: combinación de días con registros en el diario y días sin registros
 *       cubiertos con el plan.
 * </ul>
 */
public enum PantryConsumptionSource {
  DIARY,
  PLAN,
  MIXED
}
