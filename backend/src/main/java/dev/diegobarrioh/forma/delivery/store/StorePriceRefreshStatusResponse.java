package dev.diegobarrioh.forma.delivery.store;

import dev.diegobarrioh.forma.application.StorePriceRefreshService;
import java.time.Instant;

/**
 * Delivery read model for {@code POST /api/v1/store-products/refresh} and {@code GET
 * /api/v1/store-products/refresh} (issue #330).
 */
public record StorePriceRefreshStatusResponse(
    String status,
    int candidates,
    int processed,
    int refreshed,
    int unavailable,
    int failed,
    Instant startedAt,
    Instant finishedAt) {

  public static StorePriceRefreshStatusResponse from(
      StorePriceRefreshService.RefreshStatus snapshot) {
    return new StorePriceRefreshStatusResponse(
        snapshot.state().name(),
        snapshot.candidates(),
        snapshot.processed(),
        snapshot.refreshed(),
        snapshot.unavailable(),
        snapshot.failed(),
        snapshot.startedAt(),
        snapshot.finishedAt());
  }
}
