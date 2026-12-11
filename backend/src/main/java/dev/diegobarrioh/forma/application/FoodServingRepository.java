package dev.diegobarrioh.forma.application;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Port over a food's portions (V49). Owned by the application side; adapters implement it
 * (ADR-001).
 */
public interface FoodServingRepository extends ServingLookup {

  /** Every portion of a food, default first and then in its own order. */
  List<FoodServing> findByFood(String foodId);

  /** One portion by id; empty when nobody wrote it. */
  @Override
  Optional<FoodServing> find(String id);

  /**
   * Resolves several portions by id in one batch so multi-day plan reads avoid N+1 lookups (issue
   * #322). Adapters may override with a single query; the default delegates to {@link
   * #find(String)} for in-memory test doubles.
   */
  default Map<String, FoodServing> findAllById(Collection<String> ids) {
    if (ids == null || ids.isEmpty()) {
      return Map.of();
    }
    Map<String, FoodServing> found = new HashMap<>();
    for (String id : ids) {
      if (id != null && !found.containsKey(id)) {
        find(id).ifPresent(serving -> found.put(id, serving));
      }
    }
    return found;
  }

  /**
   * Takes the default marker off whichever portion of this food holds it, if any.
   *
   * <p>Separate from saving the new default because the order matters: the unique index permits one
   * marked portion per food, so setting before clearing trips it.
   */
  void clearDefault(String foodId);

  /**
   * Removes one portion.
   *
   * @return {@code true} when a row was removed
   */
  boolean delete(String id);

  /** The portion meant by "one serving", or empty when nobody has decided one. */
  Optional<FoodServing> findDefault(String foodId);

  /** Writes the portion, inserting it or overwriting the one with the same id. */
  void save(FoodServing serving);

  /**
   * Removes every portion of a food.
   *
   * <p>For when the food itself goes: a portion is part of a food rather than a thing that refers
   * to one, so it has nothing to mean once the food is gone. Deleting it here rather than through
   * ON DELETE CASCADE keeps the consequence where somebody reading the service can see it.
   */
  void deleteByFood(String foodId);

  /**
   * Removes a food's default portion, leaving its named ones alone.
   *
   * @return {@code true} when a row was removed
   */
  boolean deleteDefault(String foodId);
}
