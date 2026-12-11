package dev.diegobarrioh.forma.domain;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

/**
 * Pure domain rule deciding how old a product's price is and whether it crossed the staleness
 * threshold (issue #318).
 *
 * <p>Framework-free (ADR-001): the backend owns the threshold and age calculation so the frontend
 * renders a ready-made read model without duplicating business rules or depending on browser clock
 * drift (ADR-006).
 */
public record StorePriceFreshness(Instant syncedAt, Integer ageDays, boolean stale) {

  /**
   * Default threshold in full days before a price is flagged as stale. Matches the weekly automatic
   * refresh cadence: days 0–7 stay quiet during a healthy weekly cycle, and day 8+ flags an ageing
   * price immediately if a sync was missed or failed.
   */
  public static final int DEFAULT_STALE_AFTER_DAYS = 7;

  private static final StorePriceFreshness NONE = new StorePriceFreshness(null, null, false);

  /**
   * Evaluates price freshness for an item.
   *
   * @param hasPrice whether the item currently carries a price; unpriced items have no price age
   * @param storeSyncedAt last sync timestamp of the backing store catalog row, or {@code null}
   * @param userCheckedAt last manual price-check timestamp on the user's shopping product, or
   *     {@code null}
   * @param refreshableFromStore whether the backing store product has an external shop id
   * @param now current instant from the application {@link java.time.Clock}
   * @param staleAfterDays full days allowed before marking the price stale (strictly greater than
   *     this threshold)
   */
  public static StorePriceFreshness evaluate(
      boolean hasPrice,
      Instant storeSyncedAt,
      Instant userCheckedAt,
      boolean refreshableFromStore,
      Instant now,
      int staleAfterDays) {
    if (!hasPrice) {
      return NONE;
    }
    Instant effectiveSyncedAt = latest(storeSyncedAt, userCheckedAt);
    if (effectiveSyncedAt == null) {
      return new StorePriceFreshness(null, null, refreshableFromStore);
    }
    long rawDays = ChronoUnit.DAYS.between(effectiveSyncedAt, now);
    int ageDays = (int) Math.min(Integer.MAX_VALUE, Math.max(0L, rawDays));
    boolean stale = ageDays > Math.max(0, staleAfterDays);
    return new StorePriceFreshness(effectiveSyncedAt, ageDays, stale);
  }

  private static Instant latest(Instant a, Instant b) {
    if (a == null) {
      return b;
    }
    if (b == null) {
      return a;
    }
    return a.isAfter(b) ? a : b;
  }
}
