package dev.diegobarrioh.forma.application;

import jakarta.annotation.PreDestroy;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Application use case for batch-refreshing every store catalog product that has a shop origin
 * (issues #318, #330).
 *
 * <p>Shared by both the weekly scheduled job ({@code StorePriceRefreshJob}) and the admin REST
 * endpoint ({@code POST /api/v1/store-products/refresh}) so the controller never depends on a
 * scheduling adapter (ADR-001) and both paths enforce a single mutual-exclusion lock: a second
 * manual trigger or a scheduled tick cannot overlap an in-flight batch.
 */
@Service
public class StorePriceRefreshService {

  private static final Logger log = LoggerFactory.getLogger(StorePriceRefreshService.class);

  @FunctionalInterface
  interface PauseStrategy {
    void pause(long millis) throws InterruptedException;
  }

  /** Lifecycle state of the batch refresh. */
  public enum RefreshState {
    IDLE,
    RUNNING,
    COMPLETED,
    FAILED
  }

  /** Counts reported at the end of a refresh batch. */
  public record RefreshSummary(int candidates, int refreshed, int unavailable, int failed) {}

  /** Snapshot of the current or most recent batch refresh, returned by the status endpoint. */
  public record RefreshStatus(
      RefreshState state,
      int candidates,
      int processed,
      int refreshed,
      int unavailable,
      int failed,
      Instant startedAt,
      Instant finishedAt) {

    public static RefreshStatus idle() {
      return new RefreshStatus(RefreshState.IDLE, 0, 0, 0, 0, 0, null, null);
    }

    static RefreshStatus running(
        int candidates,
        int processed,
        int refreshed,
        int unavailable,
        int failed,
        Instant startedAt) {
      return new RefreshStatus(
          RefreshState.RUNNING,
          candidates,
          processed,
          refreshed,
          unavailable,
          failed,
          startedAt,
          null);
    }

    static RefreshStatus completed(
        int candidates,
        int processed,
        int refreshed,
        int unavailable,
        int failed,
        Instant startedAt,
        Instant finishedAt) {
      return new RefreshStatus(
          RefreshState.COMPLETED,
          candidates,
          processed,
          refreshed,
          unavailable,
          failed,
          startedAt,
          finishedAt);
    }

    static RefreshStatus failed(
        int candidates,
        int processed,
        int refreshed,
        int unavailable,
        int failed,
        Instant startedAt,
        Instant finishedAt) {
      return new RefreshStatus(
          RefreshState.FAILED,
          candidates,
          processed,
          refreshed,
          unavailable,
          failed,
          startedAt,
          finishedAt);
    }
  }

  private final StoreProductService storeProductService;
  private final Clock clock;
  private final long delayMs;
  private final PauseStrategy pauseStrategy;
  private final Executor executor;
  private final ExecutorService ownedExecutor;
  private final AtomicBoolean running = new AtomicBoolean(false);
  private final AtomicReference<RefreshStatus> currentStatus =
      new AtomicReference<>(RefreshStatus.idle());

  @Autowired
  public StorePriceRefreshService(
      StoreProductService storeProductService,
      Clock clock,
      @Value("${forma.store-prices.refresh.delay-ms:2000}") long delayMs) {
    ExecutorService singleThread =
        Executors.newSingleThreadExecutor(
            runnable -> {
              Thread thread = new Thread(runnable, "store-price-refresh");
              thread.setDaemon(true);
              return thread;
            });
    this.storeProductService = storeProductService;
    this.clock = clock;
    this.delayMs = Math.max(0L, delayMs);
    this.pauseStrategy = Thread::sleep;
    this.executor = singleThread;
    this.ownedExecutor = singleThread;
  }

  StorePriceRefreshService(
      StoreProductService storeProductService,
      Clock clock,
      long delayMs,
      PauseStrategy pauseStrategy,
      Executor executor) {
    this.storeProductService = storeProductService;
    this.clock = clock;
    this.delayMs = Math.max(0L, delayMs);
    this.pauseStrategy = pauseStrategy;
    this.executor = executor;
    this.ownedExecutor = null;
  }

  @PreDestroy
  void shutdown() {
    if (ownedExecutor != null) {
      ownedExecutor.shutdownNow();
    }
  }

  /** Current or most recent batch refresh snapshot. */
  public RefreshStatus status() {
    return currentStatus.get();
  }

  /**
   * Starts a background batch refresh for every refreshable product (admin trigger).
   *
   * <p>Runs asynchronously so ~23+ sequential store requests with polite pauses never hit reverse
   * proxy HTTP timeouts or drop when a mobile browser suspends the tab.
   *
   * @throws ConflictException when another batch (manual or scheduled) is already in progress
   */
  public RefreshStatus startRefreshAll() {
    if (!running.compareAndSet(false, true)) {
      throw new ConflictException("Ya hay una sincronización de precios en marcha.");
    }
    Instant startedAt = Instant.now(clock);
    currentStatus.set(RefreshStatus.running(0, 0, 0, 0, 0, startedAt));
    try {
      executor.execute(
          () -> {
            try {
              executeBatch(startedAt);
            } catch (RuntimeException ex) {
              log.warn("Error inesperado en la sincronización de precios en segundo plano", ex);
            } finally {
              running.set(false);
            }
          });
    } catch (RuntimeException ex) {
      currentStatus.set(RefreshStatus.failed(0, 0, 0, 0, 0, startedAt, Instant.now(clock)));
      running.set(false);
      throw ex;
    }
    return currentStatus.get();
  }

  /**
   * Runs a full batch synchronously on the caller's thread when no other refresh is in progress
   * (used by the scheduled job). Returns empty instead of overlapping if a batch is already active.
   */
  public Optional<RefreshSummary> tryRefreshAll() {
    if (!running.compareAndSet(false, true)) {
      log.info("Refresco de precios omitido: ya hay una sincronización en marcha.");
      return Optional.empty();
    }
    Instant startedAt = Instant.now(clock);
    currentStatus.set(RefreshStatus.running(0, 0, 0, 0, 0, startedAt));
    try {
      return Optional.of(executeBatch(startedAt));
    } finally {
      running.set(false);
    }
  }

  private RefreshSummary executeBatch(Instant startedAt) {
    int total = 0;
    int processed = 0;
    int refreshed = 0;
    int unavailable = 0;
    int failed = 0;
    try {
      List<CatalogStoreProduct> candidates = storeProductService.findRefreshable();
      total = candidates.size();
      currentStatus.set(RefreshStatus.running(total, 0, 0, 0, 0, startedAt));

      for (int i = 0; i < total; i++) {
        if (i > 0 && delayMs > 0) {
          try {
            pauseStrategy.pause(delayMs);
          } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            log.warn(
                "Refresco automático de precios interrumpido tras procesar {}/{} productos",
                i,
                total);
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
        processed++;
        currentStatus.set(
            RefreshStatus.running(total, processed, refreshed, unavailable, failed, startedAt));
      }

      Instant finishedAt = Instant.now(clock);
      currentStatus.set(
          RefreshStatus.completed(
              total, processed, refreshed, unavailable, failed, startedAt, finishedAt));
      log.info(
          "Refresco de precios de tienda completado: {} actualizados, {} no disponibles, {} con"
              + " error (de {} candidatos)",
          refreshed,
          unavailable,
          failed,
          total);
      return new RefreshSummary(total, refreshed, unavailable, failed);
    } catch (RuntimeException ex) {
      currentStatus.set(
          RefreshStatus.failed(
              total, processed, refreshed, unavailable, failed, startedAt, Instant.now(clock)));
      throw ex;
    }
  }
}
