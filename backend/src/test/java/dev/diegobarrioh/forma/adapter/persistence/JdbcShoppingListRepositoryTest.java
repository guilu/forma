package dev.diegobarrioh.forma.adapter.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import dev.diegobarrioh.forma.application.ActiveShoppingList;
import dev.diegobarrioh.forma.application.ShoppingListRepository;
import dev.diegobarrioh.forma.application.StoredShoppingListItem;
import dev.diegobarrioh.forma.bootstrap.LegacyUserBootstrap;
import dev.diegobarrioh.forma.domain.MealType;
import dev.diegobarrioh.forma.domain.ShoppingListItem;
import dev.diegobarrioh.forma.domain.ShoppingListItemUse;
import dev.diegobarrioh.forma.domain.ShoppingListSource;
import dev.diegobarrioh.forma.domain.ShoppingListUncoveredItem;
import dev.diegobarrioh.forma.domain.ShoppingListUncoveredReason;
import dev.diegobarrioh.forma.domain.ShoppingUnit;
import java.math.BigDecimal;
import java.time.DayOfWeek;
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
import org.springframework.test.context.TestPropertySource;

/**
 * Integration test for {@link JdbcShoppingListRepository} (FOR-39, FOR-108, FOR-109) against the
 * in-memory PostgreSQL-mode H2 with Flyway applied (ADR-007). Uses its own H2 database and fixture
 * (not the shared {@code application-test.yml} database) so clearing {@code shopping_lists} /
 * {@code shopping_list_items} between tests never affects other {@code @SpringBootTest} classes.
 *
 * <p>FOR-145c (migration V33): {@code shopping_lists.user_id} FK-references {@code users(id)}, so
 * every call is scoped through the always-present legacy placeholder account.
 */
@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(
    properties =
        "spring.datasource.url=jdbc:h2:mem:shopping_list_repository;MODE=PostgreSQL;DB_CLOSE_DELAY=-1")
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
    assertThat(active.source()).isEqualTo(ShoppingListSource.CATALOG);
    assertThat(active.sourcePlanId()).isNull();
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
    LocalDate weekStart = LocalDate.of(2026, 7, 13);
    Instant newGeneratedAt = Instant.parse("2026-07-13T09:00:00Z");
    List<ShoppingListItem> newItems =
        List.of(
            new ShoppingListItem("p3", 1, new BigDecimal("2.50"), false, ShoppingUnit.UD, null));

    ActiveShoppingList regenerated =
        repository
            .regenerate(
                OWNER, newItems, weekStart, newGeneratedAt, ShoppingListSource.CATALOG, null)
            .orElseThrow();

    assertThat(regenerated.generatedAt()).isEqualTo(newGeneratedAt);
    assertThat(regenerated.weekStartDate()).isEqualTo(weekStart);
    assertThat(regenerated.source()).isEqualTo(ShoppingListSource.CATALOG);
    assertThat(regenerated.sourcePlanId()).isNull();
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
            .regenerate(
                OWNER,
                List.of(),
                LocalDate.of(2026, 7, 13),
                Instant.parse("2026-07-13T09:00:00Z"),
                ShoppingListSource.CATALOG,
                null)
            .orElseThrow();

    assertThat(regenerated.items()).isEmpty();
  }

  /**
   * El repositorio guarda exactamente el {@code weekStartDate} calculado por el servicio con su
   * {@code Clock} (sin recalcular lunes en UTC), y persiste origen y plan.
   */
  @Test
  void regeneratePersistsGivenWeekStartDateAndPlanSource() {
    UUID planId = UUID.randomUUID();
    jdbcTemplate.update(
        "INSERT INTO nutrition_plan (id, user_id, name, status, generated_by)"
            + " VALUES (?, ?, 'Plan de prueba compra', 'DRAFT', 'HUMAN')",
        planId,
        OWNER);
    try {
      // 2026-12-06T23:30:00Z es lunes 7 de diciembre en Europe/Madrid (domingo 6 en UTC).
      // El repositorio debe respetar el 2026-12-07 que le entrega el servicio, no moverlo al
      // 30-nov.
      LocalDate madridMonday = LocalDate.of(2026, 12, 7);
      Instant madridMondayInstant = Instant.parse("2026-12-06T23:30:00Z");

      ActiveShoppingList regenerated =
          repository
              .regenerate(
                  OWNER,
                  List.of(),
                  madridMonday,
                  madridMondayInstant,
                  ShoppingListSource.PLAN,
                  planId)
              .orElseThrow();

      assertThat(regenerated.weekStartDate()).isEqualTo(madridMonday);
      assertThat(regenerated.source()).isEqualTo(ShoppingListSource.PLAN);
      assertThat(regenerated.sourcePlanId()).isEqualTo(planId);

      ActiveShoppingList reread = repository.findActive(OWNER).orElseThrow();
      assertThat(reread.weekStartDate()).isEqualTo(madridMonday);
      assertThat(reread.source()).isEqualTo(ShoppingListSource.PLAN);
      assertThat(reread.sourcePlanId()).isEqualTo(planId);

      // Borrar el plan origen no debe fallar por FK: ON DELETE SET NULL limpia el puntero.
      jdbcTemplate.update("DELETE FROM nutrition_plan WHERE id = ?", planId);
      ActiveShoppingList afterPlanDeleted = repository.findActive(OWNER).orElseThrow();
      assertThat(afterPlanDeleted.source()).isEqualTo(ShoppingListSource.PLAN);
      assertThat(afterPlanDeleted.sourcePlanId()).isNull();
    } finally {
      jdbcTemplate.update("DELETE FROM nutrition_plan WHERE id = ?", planId);
    }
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

    LocalDate weekStart = LocalDate.of(2026, 8, 3);
    Instant generatedAt = Instant.parse("2026-08-07T10:00:00Z");
    var created =
        repository.regenerate(
            OWNER,
            List.of(
                new ShoppingListItem(
                    "p1", 2, new BigDecimal("1.55"), false, ShoppingUnit.UD, null)),
            weekStart,
            generatedAt,
            ShoppingListSource.CATALOG,
            null);

    assertThat(created).isPresent();
    assertThat(created.get().items()).hasSize(1);
    assertThat(created.get().weekStartDate()).isEqualTo(weekStart);
    assertThat(created.get().source()).isEqualTo(ShoppingListSource.CATALOG);
    assertThat(repository.findActive(OWNER)).isPresent();
  }

  /**
   * Y solo la primera: regenerar otra vez reescribe la que hay en vez de acumular listas activas.
   */
  @Test
  void regeneratingAgainKeepsOneActiveList() {
    LocalDate weekStart = LocalDate.of(2026, 8, 3);
    Instant generatedAt = Instant.parse("2026-08-07T10:00:00Z");
    repository.regenerate(
        OWNER, List.of(), weekStart, generatedAt, ShoppingListSource.CATALOG, null);
    repository.regenerate(
        OWNER, List.of(), weekStart, generatedAt.plusSeconds(60), ShoppingListSource.CATALOG, null);

    assertThat(
            jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM shopping_lists WHERE user_id = ? AND status = 'ACTIVE'",
                Integer.class,
                OWNER))
        .isEqualTo(1);
  }

  @Test
  void regeneratePersistsItemUsesInOrderAndDeletesCascadeWhenItemIsRemovedOrReplaced() {
    LocalDate weekStart = LocalDate.of(2026, 8, 3);
    Instant generatedAt = Instant.parse("2026-08-07T10:00:00Z");
    List<ShoppingListItemUse> chickenUses =
        List.of(
            new ShoppingListItemUse(
                DayOfWeek.MONDAY, MealType.LUNCH, "Comida", null, new BigDecimal("280.0")),
            new ShoppingListItemUse(
                DayOfWeek.WEDNESDAY,
                MealType.LUNCH,
                "Comida",
                "Pollo al curry con arroz",
                new BigDecimal("200.5")),
            new ShoppingListItemUse(
                DayOfWeek.FRIDAY, MealType.DINNER, "Cena", null, new BigDecimal("200.0")));

    ActiveShoppingList regenerated =
        repository
            .regenerate(
                OWNER,
                List.of(
                    new ShoppingListItem(
                        "p-chicken",
                        2,
                        new BigDecimal("11.00"),
                        false,
                        ShoppingUnit.UD,
                        3,
                        chickenUses),
                    new ShoppingListItem(
                        "p-soap", 1, new BigDecimal("2.00"), false, ShoppingUnit.UD, null)),
                weekStart,
                generatedAt,
                ShoppingListSource.PLAN,
                null)
            .orElseThrow();

    var chickenItem =
        regenerated.items().stream()
            .filter(stored -> stored.item().productId().equals("p-chicken"))
            .findFirst()
            .orElseThrow();
    var soapItem =
        regenerated.items().stream()
            .filter(stored -> stored.item().productId().equals("p-soap"))
            .findFirst()
            .orElseThrow();

    assertThat(chickenItem.item().uses()).containsExactlyElementsOf(chickenUses);
    assertThat(chickenItem.item().requiredGrams()).isEqualByComparingTo("680.5");
    assertThat(soapItem.item().uses()).isEmpty();
    assertThat(soapItem.item().requiredGrams()).isNull();

    // findItem also loads uses so single-item reads stay consistent.
    var foundChicken = repository.findItem(OWNER, chickenItem.id()).orElseThrow();
    assertThat(foundChicken.item().uses()).containsExactlyElementsOf(chickenUses);

    // ON DELETE CASCADE: removing the item removes its child use rows.
    assertThat(repository.deleteItem(OWNER, chickenItem.id())).isTrue();
    assertThat(
            jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM shopping_list_item_use WHERE shopping_list_item_id = ?",
                Integer.class,
                UUID.fromString(chickenItem.id())))
        .isZero();

    // Regenerating from catalog leaves zero use rows.
    repository.regenerate(
        OWNER,
        List.of(
            new ShoppingListItem(
                "p-soap", 1, new BigDecimal("2.00"), false, ShoppingUnit.UD, null)),
        weekStart,
        generatedAt.plusSeconds(60),
        ShoppingListSource.CATALOG,
        null);
    assertThat(
            jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM shopping_list_item_use", Integer.class))
        .isZero();
  }

  @Test
  void regeneratePersistsUncoveredEntriesInOrderReplacesOnRegenerateAndCascadesOnListDelete() {
    LocalDate weekStart = LocalDate.of(2026, 8, 3);
    Instant generatedAt = Instant.parse("2026-08-07T10:00:00Z");
    List<ShoppingListUncoveredItem> uncovered =
        List.of(
            new ShoppingListUncoveredItem(
                DayOfWeek.MONDAY,
                MealType.SNACK,
                "Merienda",
                ShoppingListUncoveredReason.INSTRUCTIONS_WITH_ITEMS,
                "Con una pieza de fruta. El Excel no dice cuál."),
            new ShoppingListUncoveredItem(
                DayOfWeek.SUNDAY,
                MealType.LUNCH,
                "Comida",
                ShoppingListUncoveredReason.INSTRUCTIONS_ONLY,
                "Comida libre controlada: una proteína, un carbohidrato y una verdura."),
            new ShoppingListUncoveredItem(
                DayOfWeek.SUNDAY,
                MealType.DINNER,
                "Cena",
                ShoppingListUncoveredReason.UNRESOLVED,
                "Receta no encontrada: guiso-borrado"));

    ActiveShoppingList regenerated =
        repository
            .regenerate(
                OWNER,
                List.of(
                    new ShoppingListItem(
                        "p1", 1, new BigDecimal("2.50"), false, ShoppingUnit.UD, 1)),
                weekStart,
                generatedAt,
                ShoppingListSource.PLAN,
                null,
                uncovered)
            .orElseThrow();

    assertThat(regenerated.uncovered()).containsExactlyElementsOf(uncovered);

    ActiveShoppingList reread = repository.findActive(OWNER).orElseThrow();
    assertThat(reread.uncovered()).containsExactlyElementsOf(uncovered);

    // Regenerating from catalog clears shopping_list_uncovered.
    ActiveShoppingList catalogList =
        repository
            .regenerate(
                OWNER,
                List.of(
                    new ShoppingListItem(
                        "p1", 1, new BigDecimal("2.50"), false, ShoppingUnit.UD, null)),
                weekStart,
                generatedAt.plusSeconds(60),
                ShoppingListSource.CATALOG,
                null,
                List.of())
            .orElseThrow();
    assertThat(catalogList.uncovered()).isEmpty();
    assertThat(
            jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM shopping_list_uncovered", Integer.class))
        .isZero();

    // ON DELETE CASCADE: deleting the parent list removes its uncovered rows.
    repository.regenerate(
        OWNER,
        List.of(new ShoppingListItem("p1", 1, new BigDecimal("2.50"), false, ShoppingUnit.UD, 1)),
        weekStart,
        generatedAt.plusSeconds(120),
        ShoppingListSource.PLAN,
        null,
        uncovered);
    assertThat(
            jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM shopping_list_uncovered", Integer.class))
        .isEqualTo(3);
    jdbcTemplate.update("DELETE FROM shopping_list_items");
    jdbcTemplate.update("DELETE FROM shopping_lists");
    assertThat(
            jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM shopping_list_uncovered", Integer.class))
        .isZero();
  }

  @Test
  void persistsQuantityCalculatedFlagAndMarksCalculatedOnManualUpdate() {
    LocalDate weekStart = LocalDate.of(2026, 7, 20);
    Instant generatedAt = Instant.parse("2026-07-20T09:00:00Z");

    ActiveShoppingList regenerated =
        repository
            .regenerate(
                OWNER,
                List.of(
                    new ShoppingListItem(
                        "p1",
                        1,
                        new BigDecimal("2.50"),
                        false,
                        ShoppingUnit.UD,
                        2,
                        List.of(),
                        false)),
                weekStart,
                generatedAt,
                ShoppingListSource.PLAN,
                null,
                List.of())
            .orElseThrow();

    StoredShoppingListItem stored = regenerated.items().get(0);
    assertThat(stored.item().quantityCalculated()).isFalse();

    StoredShoppingListItem reread = repository.findActive(OWNER).orElseThrow().items().get(0);
    assertThat(reread.item().quantityCalculated()).isFalse();

    StoredShoppingListItem edited =
        repository.updateQuantity(OWNER, stored.id(), 3, new BigDecimal("7.50")).orElseThrow();
    assertThat(edited.item().quantity()).isEqualTo(3);
    assertThat(edited.item().quantityCalculated()).isTrue();
  }

  @Test
  void persistsCatalogFingerprintForPlanListsAndClearsItForCatalogLists() {
    LocalDate weekStart = LocalDate.of(2026, 7, 27);
    Instant generatedAt = Instant.parse("2026-07-27T09:00:00Z");
    String fingerprint = "a".repeat(64);

    // Lista previa sin huella (migración V78 deja NULL en filas existentes).
    assertThat(repository.findActive(OWNER).orElseThrow().catalogFingerprint()).isNull();

    ActiveShoppingList planList =
        repository
            .regenerate(
                OWNER,
                List.of(
                    new ShoppingListItem(
                        "p1", 1, new BigDecimal("2.50"), false, ShoppingUnit.UD, 1)),
                weekStart,
                generatedAt,
                ShoppingListSource.PLAN,
                null,
                List.of(),
                fingerprint)
            .orElseThrow();
    assertThat(planList.catalogFingerprint()).isEqualTo(fingerprint);
    assertThat(repository.findActive(OWNER).orElseThrow().catalogFingerprint())
        .isEqualTo(fingerprint);

    ActiveShoppingList catalogList =
        repository
            .regenerate(
                OWNER,
                List.of(
                    new ShoppingListItem(
                        "p1", 1, new BigDecimal("2.50"), false, ShoppingUnit.UD, null)),
                weekStart,
                generatedAt.plusSeconds(60),
                ShoppingListSource.CATALOG,
                null,
                List.of(),
                null)
            .orElseThrow();
    assertThat(catalogList.catalogFingerprint()).isNull();
    assertThat(repository.findActive(OWNER).orElseThrow().catalogFingerprint()).isNull();
  }

  @Test
  void addsAndRoundTripsFreeTextAndCatalogManualItems() {
    LocalDate weekStart = LocalDate.of(2026, 7, 27);
    Instant now = Instant.parse("2026-07-27T10:00:00Z");

    StoredShoppingListItem freeText =
        repository.addItem(
            OWNER,
            ShoppingListItem.manualText(
                "Fruta", 7, ShoppingUnit.UD, "Con una pieza de fruta. El Excel no dice cuál."),
            weekStart,
            now);
    StoredShoppingListItem storeBacked =
        repository.addItem(
            OWNER,
            ShoppingListItem.manualProduct(
                "p1", "oats", 2, new BigDecimal("3.90"), ShoppingUnit.PAQUETE, null),
            weekStart,
            now);

    ActiveShoppingList active = repository.findActive(OWNER).orElseThrow();
    assertThat(active.items())
        .anySatisfy(
            stored -> {
              assertThat(stored.id()).isEqualTo(freeText.id());
              assertThat(stored.item().isManual()).isTrue();
              assertThat(stored.item().productId()).isNull();
              assertThat(stored.item().customName()).isEqualTo("Fruta");
              assertThat(stored.item().quantity()).isEqualTo(7);
              assertThat(stored.item().estimatedCostEur()).isNull();
              assertThat(stored.item().uncoveredText())
                  .isEqualTo("Con una pieza de fruta. El Excel no dice cuál.");
            })
        .anySatisfy(
            stored -> {
              assertThat(stored.id()).isEqualTo(storeBacked.id());
              assertThat(stored.item().isManual()).isTrue();
              assertThat(stored.item().productId()).isEqualTo("p1");
              assertThat(stored.item().foodId()).isEqualTo("oats");
              assertThat(stored.item().customName()).isNull();
              assertThat(stored.item().quantity()).isEqualTo(2);
              assertThat(stored.item().estimatedCostEur()).isEqualByComparingTo("3.90");
              assertThat(stored.item().unit()).isEqualTo(ShoppingUnit.PAQUETE);
            });
  }
}
