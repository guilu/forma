package dev.diegobarrioh.forma.domain;

/**
 * Origen de una lista de la compra: generada a partir del plan nutricional activo o del catálogo
 * completo de productos cuando el plan no aporta alimentos para esa semana.
 */
public enum ShoppingListSource {
  PLAN,
  CATALOG
}
