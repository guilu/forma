package dev.diegobarrioh.forma.adapter.scheduling;

import dev.diegobarrioh.forma.application.CatalogStoreProduct;
import dev.diegobarrioh.forma.application.NotFoundException;
import dev.diegobarrioh.forma.application.StoreCatalogUnavailableException;
import dev.diegobarrioh.forma.application.StoreProductService;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Periodically refreshes prices and availability for catalog products that have a shop origin
 * ({@code external_id}), reusing {@link StoreProductService#refresh} (issue #318).
 *
 * <p>Driving adapter mirroring {@link PlanLeadRetentionJob}: the schedule and pacing live here as
 * infrastructure, while the refresh semantics stay in {@link StoreProductService}.
 *
 * <p>Conservative by design for a personal server: runs once a week in the early hours by default,
 * requests one product at a time with a configurable pause between calls, and logs and continues if
 * any single product fails so one hiccup never aborts the batch. Can be disabled via {@code
 * forma.store-prices.refresh.enabled=false} (and is disabled in {@code application-test.yml} so
 * tests never trigger external store calls).
 */
@Component
@ConditionalOnProperty(
    name = "forma.store-prices.refresh.enabled",
    havingValue = "true",
    matchIfMissing = true)
public class StorePriceRefreshJob {

  private static final Logger log = LoggerFactory.getLogger(StorePriceRefreshJob.class);

  @FunctionalInterface
  interface PauseStrategy {
    void pause(long millis) throws InterruptedException;
  }

  /** Counts reported at the end of a refresh batch. */
  public record RefreshSummary(int candidates, int refreshed, int unavailable, int failed) {}

  private final StoreProductService storeProductService;
  private final long delayMs;
  private final PauseStrategy pauseStrategy;

  @Autowired
  public StorePriceRefreshJob(
      StoreProductService storeProductService,
      @Value("${forma.store-prices.refresh.delay-ms:2000}") long delayMs) {
    this(storeProductService, delayMs, Thread::sleep);
  }

  StorePriceRefreshJob(
      StoreProductService storeProductService, long delayMs, PauseStrategy pauseStrategy) {
    this.storeProductService = storeProductService;
    this.delayMs = Math.max(0L, delayMs);
    this.pauseStrategy = pauseStrategy;
  }

  /**
   * Runs weekly at 04:15 UTC on Sundays by default (quiet hour, matching Mercadona's weekly price
   * cadence).
   */
  @Scheduled(cron = "${forma.store-prices.refresh.cron:0 15 4 * * SUN}", zone = "UTC")
  public void runScheduledRefresh() {
    refreshAll();
  }

  /** Refreshes every catalog product that has a shop origin, one by one with a polite pause. */
  public RefreshSummary refreshAll() {
    List<CatalogStoreProduct> candidates = storeProductService.findRefreshable();
    int refreshed = 0;
    int unavailable = 0;
    int failed = 0;

    for (int i = 0; i < candidates.size(); i++) {
      if (i > 0 && delayMs > 0) {
        try {
          pauseStrategy.pause(delayMs);
        } catch (InterruptedException ex) {
          Thread.currentThread().interrupt();
          log.warn(
              "Refresco automático de precios interrumpido tras procesar {}/{} productos",
              i,
              candidates.size());
          break;
        }
      }

      CatalogStoreProduct candidate = candidates.get(i);
      try {
        CatalogStoreProduct updated = storeProductService.refresh(candidate.id());
        if (updated.available()) {
          refreshed++;
        } else {
          unavailable++;
          log.info(
              "Refresco de precios: {} ({}) marcado como no disponible por la tienda",
              candidate.id(),
              candidate.store());
        }
      } catch (NotFoundException ex) {
        unavailable++;
        log.info(
            "Refresco de precios: {} ({}) ya no existe en la tienda ({})",
            candidate.id(),
            candidate.store(),
            ex.getMessage());
      } catch (StoreCatalogUnavailableException ex) {
        failed++;
        log.warn(
            "Refresco de precios: no se pudo actualizar {} ({}): {}",
            candidate.id(),
            candidate.store(),
            ex.getMessage());
      } catch (RuntimeException ex) {
        failed++;
        log.warn(
            "Refresco de precios: error inesperado al actualizar {} ({}): {}",
            candidate.id(),
            candidate.store(),
            ex.getMessage());
      }
    }

    log.info(
        "Refresco de precios de tienda completado: {} actualizados, {} no disponibles, {} con"
            + " error (de {} candidatos)",
        refreshed,
        unavailable,
        failed,
        candidates.size());
    return new RefreshSummary(candidates.size(), refreshed, unavailable, failed);
  }
}
