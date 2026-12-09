package dev.diegobarrioh.forma.domain;

/**
 * Origen de una existencia en despensa (issue #307):
 *
 * <ul>
 *   <li>{@link #AUTO}: calculada automáticamente a partir de lo sobrante al cerrar la semana
 *       anterior.
 *   <li>{@link #MANUAL}: introducida o corregida a mano por el usuario.
 * </ul>
 */
public enum PantryItemSource {
  AUTO,
  MANUAL
}
