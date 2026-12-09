package dev.diegobarrioh.forma.domain;

/**
 * Why a planned meal or line was not covered by the generated shopping list (issue #305).
 *
 * <p>Framework-free domain enum (ADR-001).
 */
public enum ShoppingListUncoveredReason {
  /** The planned meal has free-text instructions and no food or recipe lines. */
  INSTRUCTIONS_ONLY,
  /** The planned meal has lines that entered the list, plus free-text instructions alongside. */
  INSTRUCTIONS_WITH_ITEMS,
  /** A planned food or recipe line could not be resolved because its reference no longer exists. */
  UNRESOLVED
}
