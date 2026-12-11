package dev.diegobarrioh.forma.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import dev.diegobarrioh.forma.domain.ShoppingCategory;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link StorePriceRefreshService} (issues #318, #330): pacing, error isolation,
 * live status reporting and mutual exclusion across manual and scheduled triggers.
 */
class StorePriceRefreshServiceTest {

  private static final Clock FIXED_CLOCK =
      Clock.fixed(Instant.parse("2026-12-11T18:00:00Z"), ZoneOffset.UTC);

  @Test
  void pausesBetweenRequestsAndContinuesAfterFailures() {
    StoreProductService storeProducts = mock(StoreProductService.class);
    CatalogStoreProduct first = catalogProduct("p-1", "101", true);
    CatalogStoreProduct second = catalogProduct("p-2", "102", true);
    CatalogStoreProduct third = catalogProduct("p-3", "103", true);
    CatalogStoreProduct fourth = catalogProduct("p-4", "104", true);

    when(storeProducts.findRefreshable()).thenReturn(List.of(first, second, third, fourth));
    when(storeProducts.refresh("p-1")).thenReturn(first);
    when(storeProducts.refresh("p-2"))
        .thenThrow(new StoreCatalogUnavailableException("Timeout contra Mercadona"));
    when(storeProducts.refresh("p-3"))
        .thenThrow(new NotFoundException("La tienda ya no lista 103"));
    when(storeProducts.refresh("p-4")).thenReturn(catalogProduct("p-4", "104", false));

    List<Long> recordedPauses = new ArrayList<>();
    StorePriceRefreshService refreshService =
        new StorePriceRefreshService(
            storeProducts, FIXED_CLOCK, 1500L, recordedPauses::add, Runnable::run);

    Optional<StorePriceRefreshService.RefreshSummary> summary = refreshService.tryRefreshAll();

    assertThat(summary).contains(new StorePriceRefreshService.RefreshSummary(4, 1, 2, 1));
    assertThat(recordedPauses).containsExactly(1500L, 1500L, 1500L);
    assertThat(refreshService.status().state())
        .isEqualTo(StorePriceRefreshService.RefreshState.COMPLETED);
    assertThat(refreshService.status().processed()).isEqualTo(4);
  }

  @Test
  void stopsCleanlyWhenInterruptedDuringPause() {
    StoreProductService storeProducts = mock(StoreProductService.class);
    CatalogStoreProduct first = catalogProduct("p-1", "101", true);
    CatalogStoreProduct second = catalogProduct("p-2", "102", true);
    when(storeProducts.findRefreshable()).thenReturn(List.of(first, second));
    when(storeProducts.refresh("p-1")).thenReturn(first);

    StorePriceRefreshService refreshService =
        new StorePriceRefreshService(
            storeProducts,
            FIXED_CLOCK,
            500L,
            millis -> {
              throw new InterruptedException("shutdown");
            },
            Runnable::run);

    try {
      StorePriceRefreshService.RefreshSummary summary =
          refreshService.tryRefreshAll().orElseThrow();
      assertThat(summary.refreshed()).isEqualTo(1);
      assertThat(Thread.currentThread().isInterrupted()).isTrue();
    } finally {
      Thread.interrupted();
    }
  }

  @Test
  void rejectsConcurrentManualAndScheduledRunsWhileBatchIsInFlight() throws Exception {
    StoreProductService storeProducts = mock(StoreProductService.class);
    CatalogStoreProduct product = catalogProduct("p-1", "101", true);
    CountDownLatch started = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);

    when(storeProducts.findRefreshable()).thenReturn(List.of(product));
    when(storeProducts.refresh("p-1"))
        .thenAnswer(
            invocation -> {
              started.countDown();
              assertThat(release.await(5, TimeUnit.SECONDS)).isTrue();
              return product;
            });

    ExecutorService executor = Executors.newSingleThreadExecutor();
    try {
      StorePriceRefreshService refreshService =
          new StorePriceRefreshService(storeProducts, FIXED_CLOCK, 0L, millis -> {}, executor);

      StorePriceRefreshService.RefreshStatus startedStatus = refreshService.startRefreshAll();
      assertThat(startedStatus.state()).isEqualTo(StorePriceRefreshService.RefreshState.RUNNING);
      assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();

      // A second manual trigger is rejected with ConflictException.
      assertThatThrownBy(refreshService::startRefreshAll)
          .isInstanceOf(ConflictException.class)
          .hasMessageContaining("en marcha");
      // A scheduled tick at the same time is skipped quietly.
      assertThat(refreshService.tryRefreshAll()).isEmpty();

      release.countDown();
      executor.shutdown();
      assertThat(executor.awaitTermination(5, TimeUnit.SECONDS)).isTrue();

      verify(storeProducts, times(1)).refresh("p-1");
      StorePriceRefreshService.RefreshStatus finished = refreshService.status();
      assertThat(finished.state()).isEqualTo(StorePriceRefreshService.RefreshState.COMPLETED);
      assertThat(finished.refreshed()).isEqualTo(1);
      assertThat(finished.unavailable()).isZero();
      assertThat(finished.failed()).isZero();
    } finally {
      release.countDown();
      executor.shutdownNow();
    }
  }

  private static CatalogStoreProduct catalogProduct(
      String id, String externalId, boolean available) {
    return new CatalogStoreProduct(
        id,
        "MERCADONA",
        "Producto " + id,
        null,
        "500 g",
        new BigDecimal("1.50"),
        "https://tienda.mercadona.es/product/" + externalId,
        ShoppingCategory.OTROS,
        null,
        externalId,
        null,
        null,
        null,
        new BigDecimal("500"),
        "G",
        available,
        null,
        null);
  }
}
