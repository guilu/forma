package dev.diegobarrioh.forma.adapter.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import dev.diegobarrioh.forma.application.ActiveShoppingList;
import dev.diegobarrioh.forma.application.ShoppingListRepository;
import dev.diegobarrioh.forma.bootstrap.LegacyUserBootstrap;
import dev.diegobarrioh.forma.domain.ShoppingListItem;
import dev.diegobarrioh.forma.domain.ShoppingUnit;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/**
 * Integration test for {@link JdbcShoppingListRepository} (FOR-39, FOR-108, FOR-109) against the
 * in-memory PostgreSQL-mode H2 with Flyway applied (ADR-007). Uses its own fixture (not the seed)
 * for determinism.
 *
 * <p>FOR-145c (migration V33): {@code shopping_lists.user_id} FK-references {@code users(id)}, so
 * every call is scoped through the always-present legacy placeholder account.
 */
@SpringBootTest
@ActiveProfiles("test")
class JdbcShoppingListRepositoryTest {

  private static final String LIST_ID = "cccccccc-cccc-cccc-cccc-cccccccccccc";
  private static final String ITEM_ID = "dddddddd-dddd-dddd-dddd-dddddddddddd";
  private static final OffsetDateTime GENERATED_AT = OffsetDateTime.parse("2026-07-06T08:00:00Z");
  private static final UUID OWNER = LegacyUserBootstrap.PLACEHOLDER_USER_ID;

  @Autowired private ShoppingListRepository repository;
  @Autowired private JdbcTemplate jdbcTemplate;

  @BeforeEach
  void seedFixture() {
    jdbcTemplate.update("DELETE FROM shopping_list_items");
    jdbcTemplate.update("DELETE FROM shopping_lists");
    jdbcTemplate.update(
        "INSERT INTO shopping_lists (id, user_id, week_start_date, status, notes, generated_at)"
            + " VALUES (?, ?, ?, 'ACTIVE', NULL, ?)",
        LIST_ID,
        OWNER,
        LocalDate.of(2026, 7, 6),
        GENERATED_AT);
    jdbcTemplate.update(
        "INSERT INTO shopping_list_items (id, shopping_list_id, product_id, quantity,"
            + " estimated_cost_eur, checked, unit, servings) VALUES"
            + " (?, ?, 'p1', 2, 3.90, FALSE, 'KG', 4)",
        ITEM_ID,
        LIST_ID);
  }

  @Test
  void findsTheActiveListWithItems() {
    ActiveShoppingList active = repository.findActive(OWNER).orElseThrow();

    assertThat(active.id()).isEqualTo(LIST_ID);
    assertThat(active.weekStartDate()).isEqualTo(LocalDate.of(2026, 7, 6));
    assertThat(active.generatedAt()).isEqualTo(GENERATED_AT.toInstant());
    assertThat(active.items())
        .singleElement()
        .satisfies(
            stored -> {
              assertThat(stored.id()).isEqualTo(ITEM_ID);
              assertThat(stored.item().productId()).isEqualTo("p1");
              assertThat(stored.item().checked()).isFalse();
              assertThat(stored.item().unit()).isEqualTo(ShoppingUnit.KG);
              assertThat(stored.item().servings()).isEqualTo(4);
            });
  }

  @Test
  void itemWithNoUnitOrServingsRecordedDefaultsUnitAndLeavesServingsNull() {
    jdbcTemplate.update("DELETE FROM shopping_list_items");
    jdbcTemplate.update(
        "INSERT INTO shopping_list_items (id, shopping_list_id, product_id, quantity,"
            + " estimated_cost_eur, checked) VALUES (?, ?, 'p2', 1, 1.00, FALSE)",
        "eeeeeeee-eeee-eeee-eeee-eeeeeeeeeeee",
        LIST_ID);

    ActiveShoppingList active = repository.findActive(OWNER).orElseThrow();

    assertThat(active.items())
        .singleElement()
        .satisfies(
            stored -> {
              assertThat(stored.item().unit()).isEqualTo(ShoppingUnit.UD);
              assertThat(stored.item().servings()).isNull();
            });
  }

  @Test
  void setsItemCheckedState() {
    assertThat(repository.setChecked(OWNER, ITEM_ID, true)).isPresent();

    assertThat(repository.findActive(OWNER).orElseThrow().items().get(0).item().checked()).isTrue();
  }

  @Test
  void setCheckedOfUnknownItemReturnsEmpty() {
    assertThat(repository.setChecked(OWNER, "00000000-0000-0000-0000-000000000000", true))
        .isEmpty();
  }

  @Test
  void regenerateReplacesItemsAndStampsGeneratedAt() {
    Instant newGeneratedAt = Instant.parse("2026-07-13T09:00:00Z");
    List<ShoppingListItem> newItems =
        List.of(
            new ShoppingListItem("p3", 1, new BigDecimal("2.50"), false, ShoppingUnit.UD, null));

    ActiveShoppingList regenerated =
        repository.regenerate(OWNER, newItems, newGeneratedAt).orElseThrow();

    assertThat(regenerated.generatedAt()).isEqualTo(newGeneratedAt);
    assertThat(regenerated.weekStartDate()).isEqualTo(LocalDate.of(2026, 7, 13));
    assertThat(regenerated.items())
        .singleElement()
        .satisfies(
            stored -> {
              assertThat(stored.item().productId()).isEqualTo("p3");
              assertThat(stored.item().quantity()).isEqualTo(1);
              assertThat(stored.item().estimatedCostEur()).isEqualByComparingTo("2.50");
              assertThat(stored.item().checked()).isFalse();
            });

    // Subsequent read reflects the rebuilt list (the original item is gone, not just amended).
    ActiveShoppingList reread = repository.findActive(OWNER).orElseThrow();
    assertThat(reread.items())
        .singleElement()
        .satisfies(s -> assertThat(s.item().productId()).isEqualTo("p3"));
  }

  @Test
  void regenerateWithEmptyItemsClearsExistingItems() {
    ActiveShoppingList regenerated =
        repository
            .regenerate(OWNER, List.of(), Instant.parse("2026-07-13T09:00:00Z"))
            .orElseThrow();

    assertThat(regenerated.items()).isEmpty();
  }

  /**
   * Regenerar una lista antigua debe mover su {@code week_start_date} al lunes de la semana en
   * curso (UTC), igual que {@code createActiveList}.
   */
  @Test
  void regenerateUpdatesWeekStartDateToMondayOfGeneratedAtInUtc() {
    // La lista sembrada es de julio (2026-07-06). El 9 de diciembre de 2026 es miércoles -> lunes
    // 7.
    Instant midWeek = Instant.parse("2026-12-09T18:30:00Z");

    ActiveShoppingList regenerated = repository.regenerate(OWNER, List.of(), midWeek).orElseThrow();

    assertThat(regenerated.weekStartDate()).isEqualTo(LocalDate.of(2026, 12, 7));
    assertThat(repository.findActive(OWNER).orElseThrow().weekStartDate())
        .isEqualTo(LocalDate.of(2026, 12, 7));

    // Domingo por la noche en UTC sigue perteneciendo a la misma semana (lunes 7, no el 14).
    Instant sundayNight = Instant.parse("2026-12-13T23:00:00Z");
    assertThat(repository.regenerate(OWNER, List.of(), sundayNight).orElseThrow().weekStartDate())
        .isEqualTo(LocalDate.of(2026, 12, 7));
  }

  @Test
  void updatesItemQuantityAndCost() {
    var updated =
        repository.updateQuantity(OWNER, ITEM_ID, 5, new BigDecimal("9.75")).orElseThrow();

    assertThat(updated.item().quantity()).isEqualTo(5);
    assertThat(updated.item().estimatedCostEur()).isEqualByComparingTo("9.75");
    // Subsequent read reflects the new quantity/cost.
    ActiveShoppingList reread = repository.findActive(OWNER).orElseThrow();
    assertThat(reread.items().get(0).item().quantity()).isEqualTo(5);
  }

  @Test
  void updateQuantityOfUnknownItemReturnsEmpty() {
    assertThat(
            repository.updateQuantity(
                OWNER, "00000000-0000-0000-0000-000000000000", 3, new BigDecimal("1.00")))
        .isEmpty();
  }

  @Test
  void findsItemById() {
    var found = repository.findItem(OWNER, ITEM_ID).orElseThrow();

    assertThat(found.id()).isEqualTo(ITEM_ID);
    assertThat(found.item().productId()).isEqualTo("p1");
  }

  @Test
  void findItemOfUnknownIdReturnsEmpty() {
    assertThat(repository.findItem(OWNER, "00000000-0000-0000-0000-000000000000")).isEmpty();
  }

  /**
   * La primera lista de una cuenta.
   *
   * <p>El agujero que cierra esto: V23 borró las listas sembradas y ningún INSERT quedó en el
   * código, así que una cuenta sin lista no podía obtener ninguna. `currentView` daba 404 y
   * regenerar —la única salida— empezaba buscando la lista que no existía. La pantalla entera
   * quedaba fuera de alcance de forma permanente.
   */
  @Test
  void regenerateCreatesTheListWhenTheAccountHasNone() {
    jdbcTemplate.update("DELETE FROM shopping_list_items");
    jdbcTemplate.update("DELETE FROM shopping_lists");
    assertThat(repository.findActive(OWNER)).isEmpty();

    Instant generatedAt = Instant.parse("2026-08-07T10:00:00Z");
    var created =
        repository.regenerate(
            OWNER,
            List.of(
                new ShoppingListItem(
                    "p1", 2, new BigDecimal("1.55"), false, ShoppingUnit.UD, null)),
            generatedAt);

    assertThat(created).isPresent();
    assertThat(created.get().items()).hasSize(1);
    // La semana empieza en lunes: el 7 de agosto de 2026 es viernes, así que su lunes es el 3.
    assertThat(created.get().weekStartDate()).isEqualTo(LocalDate.of(2026, 8, 3));
    assertThat(repository.findActive(OWNER)).isPresent();
  }

  /**
   * Y solo la primera: regenerar otra vez reescribe la que hay en vez de acumular listas activas.
   */
  @Test
  void regeneratingAgainKeepsOneActiveList() {
    Instant generatedAt = Instant.parse("2026-08-07T10:00:00Z");
    repository.regenerate(OWNER, List.of(), generatedAt);
    repository.regenerate(OWNER, List.of(), generatedAt.plusSeconds(60));

    assertThat(
            jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM shopping_lists WHERE user_id = ? AND status = 'ACTIVE'",
                Integer.class,
                OWNER))
        .isEqualTo(1);
  }
}
