package dev.diegobarrioh.forma.application;

import dev.diegobarrioh.forma.domain.PantryItem;
import java.time.Instant;
import java.util.Objects;

/**
 * Persisted pantry row carrying its generated id and last-updated timestamp alongside the domain
 * {@link PantryItem} (issue #307).
 */
public record StoredPantryItem(String id, PantryItem item, Instant updatedAt) {

  public StoredPantryItem {
    if (id == null || id.isBlank()) {
      throw new IllegalArgumentException("id must not be blank");
    }
    Objects.requireNonNull(item, "item must not be null");
    Objects.requireNonNull(updatedAt, "updatedAt must not be null");
  }
}
