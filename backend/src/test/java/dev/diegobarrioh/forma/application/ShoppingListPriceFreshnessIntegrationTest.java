package dev.diegobarrioh.forma.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import dev.diegobarrioh.forma.bootstrap.LegacyUserBootstrap;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

/**
 * Integration tests verifying price age, staleness flagging, and unavailable product handling in
 * {@link ShoppingListService} (issue #318).
 */
@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(
    properties =
        "spring.datasource.url=jdbc:h2:mem:forma_shopping_price_freshness;MODE=PostgreSQL;DB_CLOSE_DELAY=-1")
class ShoppingListPriceFreshnessIntegrationTest {

  private static final UUID USER_ID = LegacyUserBootstrap.PLACEHOLDER_USER_ID;

  @Autowired private ShoppingListService shoppingListService;
  @Autowired private JdbcTemplate jdbcTemplate;

  @MockBean private CurrentUserProvider currentUserProvider;

  @BeforeEach
  void setUpUser() {
    when(currentUserProvider.currentUserId()).thenReturn(USER_ID);
  }

  @Test
  void reportsPriceAgeStalenessAndUnavailableProductsAndExcludesUnavailableOnRegenerate() {
    Instant now = Instant.now();
    Instant twelveDaysAgo = now.minus(12, ChronoUnit.DAYS);
    Instant twoDaysAgo = now.minus(2, ChronoUnit.DAYS);

    jdbcTemplate.update(
        "UPDATE store_product SET available = TRUE, last_synced_at = ? WHERE id = 'mercadona-oats'",
        Timestamp.from(twelveDaysAgo));
    jdbcTemplate.update(
        "UPDATE store_product SET available = TRUE, last_synced_at = ? WHERE id = 'mercadona-eggs'",
        Timestamp.from(twoDaysAgo));
    jdbcTemplate.update(
        "UPDATE store_product SET available = TRUE, last_synced_at = NULL"
            + " WHERE id = 'mercadona-tuna'");

    // Generate catalog list while all three products are available.
    ShoppingListView generated = shoppingListService.regenerate();

    ShoppingListView.Entry oats = findByName(generated, "avena");
    assertThat(oats.priceStale()).isTrue();
    assertThat(oats.priceAgeDays()).isGreaterThanOrEqualTo(11);
    assertThat(oats.productAvailable()).isTrue();

    ShoppingListView.Entry eggs = findByName(generated, "Huevos grandes");
    assertThat(eggs.priceStale()).isFalse();
    assertThat(eggs.priceAgeDays()).isLessThanOrEqualTo(3);
    assertThat(eggs.productAvailable()).isTrue();

    ShoppingListView.Entry tuna = findByName(generated, "Atún");
    assertThat(tuna.priceStale()).isTrue();
    assertThat(tuna.priceAgeDays()).isNull();
    assertThat(tuna.productAvailable()).isTrue();

    // Mark tuna unavailable in the catalog: current view flags it immediately without dropping
    // the existing list row, and the next regenerate excludes it.
    jdbcTemplate.update("UPDATE store_product SET available = FALSE WHERE id = 'mercadona-tuna'");

    ShoppingListView afterUnavailable = shoppingListService.currentView();
    assertThat(findByName(afterUnavailable, "Atún").productAvailable()).isFalse();

    ShoppingListView regenerated = shoppingListService.regenerate();
    assertThat(regenerated.items())
        .noneMatch(entry -> entry.productName().toLowerCase().contains("atún"));
  }

  private static ShoppingListView.Entry findByName(ShoppingListView view, String fragment) {
    return view.items().stream()
        .filter(entry -> entry.productName().toLowerCase().contains(fragment.toLowerCase()))
        .findFirst()
        .orElseThrow(() -> new AssertionError("No item matching " + fragment));
  }
}
