package dev.diegobarrioh.forma.adapter.scheduling;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import dev.diegobarrioh.forma.application.CatalogStoreProduct;
import dev.diegobarrioh.forma.application.NotFoundException;
import dev.diegobarrioh.forma.application.StoreCatalogUnavailableException;
import dev.diegobarrioh.forma.application.StoreProductService;
import dev.diegobarrioh.forma.domain.ShoppingCategory;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;

/**
 * Unit and configuration-gate tests for {@link StorePriceRefreshJob} (issue #318).
 *
 * <p>Verifies polite pacing between store requests, error isolation, and that the job bean is
 * disabled in the {@code test} profile so scheduled refreshes never run during the test suite.
 */
@SpringBootTest
@ActiveProfiles("test")
class StorePriceRefreshJobTest {

  @Autowired private ApplicationContext context;

  @Test
  void jobIsDisabledByDefaultInTestProfile() {
    assertThat(context.getBeansOfType(StorePriceRefreshJob.class)).isEmpty();
  }

  @Test
  void pausesBetweenRequestsAndContinuesAfterFailures() {
    StoreProductService service = mock(StoreProductService.class);
    CatalogStoreProduct first = catalogProduct("p-1", "101", true);
    CatalogStoreProduct second = catalogProduct("p-2", "102", true);
    CatalogStoreProduct third = catalogProduct("p-3", "103", true);
    CatalogStoreProduct fourth = catalogProduct("p-4", "104", true);

    when(service.findRefreshable()).thenReturn(List.of(first, second, third, fourth));
    when(service.refresh("p-1")).thenReturn(first);
    when(service.refresh("p-2"))
        .thenThrow(new StoreCatalogUnavailableException("Timeout contra Mercadona"));
    when(service.refresh("p-3")).thenThrow(new NotFoundException("La tienda ya no lista 103"));
    when(service.refresh("p-4")).thenReturn(catalogProduct("p-4", "104", false));

    List<Long> recordedPauses = new ArrayList<>();
    StorePriceRefreshJob job = new StorePriceRefreshJob(service, 1500L, recordedPauses::add);

    StorePriceRefreshJob.RefreshSummary summary = job.refreshAll();

    assertThat(summary).isEqualTo(new StorePriceRefreshJob.RefreshSummary(4, 1, 2, 1));
    // Pause sits strictly between requests: 3 gaps for 4 products, never before first or after
    // last.
    assertThat(recordedPauses).containsExactly(1500L, 1500L, 1500L);
  }

  @Test
  void stopsCleanlyWhenInterruptedDuringPause() {
    StoreProductService service = mock(StoreProductService.class);
    CatalogStoreProduct first = catalogProduct("p-1", "101", true);
    CatalogStoreProduct second = catalogProduct("p-2", "102", true);
    when(service.findRefreshable()).thenReturn(List.of(first, second));
    when(service.refresh("p-1")).thenReturn(first);

    StorePriceRefreshJob job =
        new StorePriceRefreshJob(
            service,
            500L,
            millis -> {
              throw new InterruptedException("shutdown");
            });

    try {
      StorePriceRefreshJob.RefreshSummary summary = job.refreshAll();
      assertThat(summary.refreshed()).isEqualTo(1);
      assertThat(Thread.currentThread().isInterrupted()).isTrue();
    } finally {
      Thread.interrupted();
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
