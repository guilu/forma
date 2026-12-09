package dev.diegobarrioh.forma.application;

import dev.diegobarrioh.forma.domain.PantryItem;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Port for per-user pantry persistence (issue #307). Owned by the application side; adapters
 * implement it (ADR-001). Every operation is scoped by {@code userId} (ADR-012).
 */
public interface PantryRepository {

  /** All pantry rows owned by {@code userId}, ordered by {@code food_id}. */
  List<StoredPantryItem> findAllByOwner(UUID userId);

  /** One pantry row for {@code (userId, foodId)}, if present. */
  Optional<StoredPantryItem> findByOwnerAndFood(UUID userId, String foodId);

  /** Inserts or replaces the caller's pantry entry for {@code item.foodId()}. */
  StoredPantryItem upsert(UUID userId, PantryItem item, Instant updatedAt);

  /** Removes the caller's pantry entry for {@code foodId}; returns true if a row was deleted. */
  boolean deleteByOwnerAndFood(UUID userId, String foodId);
}
