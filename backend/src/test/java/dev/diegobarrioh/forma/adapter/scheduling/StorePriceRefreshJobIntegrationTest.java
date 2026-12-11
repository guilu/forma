package dev.diegobarrioh.forma.adapter.scheduling;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;

import dev.diegobarrioh.forma.adapter.mercadona.MercadonaHttpTransport;
import dev.diegobarrioh.forma.adapter.mercadona.MercadonaProductNotFoundException;
import dev.diegobarrioh.forma.application.CatalogStoreProduct;
import dev.diegobarrioh.forma.application.StoreCatalogUnavailableException;
import dev.diegobarrioh.forma.application.StorePriceRefreshService;
import dev.diegobarrioh.forma.application.StoreProductRepository;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

/**
 * End-to-end verification of {@link StorePriceRefreshJob} with a mocked {@link
 * MercadonaHttpTransport} and an isolated H2 database (issue #318).
 */
@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(
    properties = {
      "spring.datasource.url=jdbc:h2:mem:forma_store_price_refresh_job;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
      "forma.store-prices.refresh.enabled=true",
      "forma.store-prices.refresh.delay-ms=0"
    })
class StorePriceRefreshJobIntegrationTest {

  private static final String PRODUCT_URL = "https://tienda.mercadona.es/api/products/";

  @Autowired private StorePriceRefreshJob job;
  @Autowired private StoreProductRepository repository;
  @Autowired private JdbcTemplate jdbcTemplate;

  @MockBean private MercadonaHttpTransport transport;

  @BeforeEach
  void resetTransportDefault() {
    doThrow(new StoreCatalogUnavailableException("Error de red simulado"))
        .when(transport)
        .get(anyString());
  }

  @Test
  void refreshesOldPricesContinuesAfterNetworkErrorAndMarksUnavailableProducts() {
    Instant oldSync = Instant.parse("2026-11-01T04:00:00Z");
    jdbcTemplate.update(
        "UPDATE store_product SET last_synced_at = ?, available = TRUE, price_eur = 1.30"
            + " WHERE id = 'mercadona-oats'",
        Timestamp.from(oldSync));
    jdbcTemplate.update(
        "UPDATE store_product SET last_synced_at = ?, available = TRUE, price_eur = 2.40"
            + " WHERE id = 'mercadona-eggs'",
        Timestamp.from(oldSync));
    jdbcTemplate.update(
        "UPDATE store_product SET last_synced_at = ?, available = TRUE, price_eur = 1.95"
            + " WHERE id = 'mercadona-tuna'",
        Timestamp.from(oldSync));
    jdbcTemplate.update(
        "UPDATE store_product SET last_synced_at = ?, available = TRUE, price_eur = 1.15"
            + " WHERE id = 'mercadona-rice'",
        Timestamp.from(oldSync));

    // 1) Oats (86341): fresh price from Mercadona.
    doReturn(
            productJson(
                "86341",
                "Copos de avena Brüggen",
                "Caja",
                "1.65",
                0.5,
                "kg",
                true,
                "https://tienda.mercadona.es/product/86341"))
        .when(transport)
        .get(PRODUCT_URL + "86341/");

    // 2) Eggs (31504): explicit network error (must not abort the rest or flip availability).
    doThrow(new StoreCatalogUnavailableException("Timeout de red"))
        .when(transport)
        .get(PRODUCT_URL + "31504/");

    // 3) Tuna (18018): shop responds 404 (product discontinued -> available = false).
    doThrow(new MercadonaProductNotFoundException("Mercadona respondió con HTTP 404"))
        .when(transport)
        .get(PRODUCT_URL + "18018/");

    // 4) Rice (5044): shop responds with published = false -> available = false.
    doReturn(
            productJson(
                "5044",
                "Arroz redondo Hacendado",
                "Paquete",
                "1.25",
                1.0,
                "kg",
                false,
                "https://tienda.mercadona.es/product/5044"))
        .when(transport)
        .get(PRODUCT_URL + "5044/");

    StorePriceRefreshService.RefreshSummary summary = job.refreshAll().orElseThrow();

    assertThat(summary.candidates()).isGreaterThanOrEqualTo(4);
    assertThat(summary.refreshed()).isGreaterThanOrEqualTo(1);
    assertThat(summary.unavailable()).isGreaterThanOrEqualTo(2);
    assertThat(summary.failed()).isGreaterThanOrEqualTo(1);

    // Refreshed product updates both price and last_synced_at.
    CatalogStoreProduct oats = repository.findById("mercadona-oats").orElseThrow();
    assertThat(oats.priceEur()).isEqualByComparingTo("1.65");
    assertThat(oats.available()).isTrue();
    assertThat(oats.lastSyncedAt()).isAfter(oldSync);

    // Network failure keeps previous price, availability and timestamp intact.
    CatalogStoreProduct eggs = repository.findById("mercadona-eggs").orElseThrow();
    assertThat(eggs.priceEur()).isEqualByComparingTo("2.40");
    assertThat(eggs.available()).isTrue();
    assertThat(eggs.lastSyncedAt()).isEqualTo(oldSync);

    // 404 marks product unavailable while preserving last known name and price.
    CatalogStoreProduct tuna = repository.findById("mercadona-tuna").orElseThrow();
    assertThat(tuna.available()).isFalse();
    assertThat(tuna.priceEur()).isEqualByComparingTo(new BigDecimal("1.95"));
    assertThat(tuna.lastSyncedAt()).isAfter(oldSync);

    // published = false marks product unavailable and updates synced timestamp.
    CatalogStoreProduct rice = repository.findById("mercadona-rice").orElseThrow();
    assertThat(rice.available()).isFalse();
    assertThat(rice.lastSyncedAt()).isAfter(oldSync);
  }

  private static String productJson(
      String id,
      String name,
      String packaging,
      String unitPrice,
      double unitSize,
      String sizeFormat,
      boolean published,
      String shareUrl) {
    return """
        {
          "id": "%s",
          "display_name": "%s",
          "packaging": "%s",
          "published": %s,
          "share_url": "%s",
          "price_instructions": {
            "unit_price": "%s",
            "unit_size": %s,
            "size_format": "%s"
          }
        }
        """
        .formatted(id, name, packaging, published, shareUrl, unitPrice, unitSize, sizeFormat);
  }
}
