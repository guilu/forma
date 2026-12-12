package dev.diegobarrioh.forma.domain;

/**
 * Origen de un artículo dentro de una lista de la compra semanal (issue #324).
 *
 * <p>{@link #PLAN} agrupa los artículos generados a partir del plan nutricional (o del respaldo de
 * catálogo cuando no hay plan). {@link #MANUAL} identifica los añadidos a mano por el usuario:
 * sobreviven a regenerar dentro de la misma semana, no cuentan como consumo para la despensa ni
 * entran en el «coste de lo que comes».
 */
public enum ShoppingListItemOrigin {
  PLAN,
  MANUAL
}
