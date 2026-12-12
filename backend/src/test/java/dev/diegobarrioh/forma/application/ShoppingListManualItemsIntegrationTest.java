package dev.diegobarrioh.forma.application;

import static org.assertj.core.api.Assertions.assertThat;

import dev.diegobarrioh.forma.bootstrap.LegacyUserBootstrap;
import dev.diegobarrioh.forma.domain.ShoppingListItemOrigin;
import dev.diegobarrioh.forma.domain.ShoppingListUncoveredItem;
import dev.diegobarrioh.forma.domain.ShoppingUnit;
import dev.diegobarrioh.forma.support.AuthTestSupport;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

/**
 * Integración extremo a extremo de los criterios de aceptación de la issue #324 contra H2+Flyway
 * real en una base aislada:
 *
 * <ul>
 *   <li>Añadir «Fruta ×7» desde el aviso de no cubiertas la deja en la lista, marca las 7 comidas
 *       como {@code coveredManually = true} y regenerar la misma semana no la borra.
 *   <li>Al cambiar de semana, los manuales no se arrastran a la lista nueva y no cuentan para la
 *       despensa.
 *   <li>Un manual con producto de tienda suma en «compra de esta semana» sin alterar «coste de lo
 *       que comes»; uno de texto libre no suma en ninguno de los dos.
 *   <li>Los manuales se pueden marcar, ajustar de cantidad y borrar como los demás.
 * </ul>
 */
@SpringBootTest
@ActiveProfiles("test")
@Import(ShoppingListManualItemsIntegrationTest.FixedClockConfig.class)
@TestPropertySource(
    properties =
        "spring.datasource.url=jdbc:h2:mem:shopping_manual_items_324;MODE=PostgreSQL;DB_CLOSE_DELAY=-1")
class ShoppingListManualItemsIntegrationTest {

  private static final UUID OWNER = LegacyUserBootstrap.PLACEHOLDER_USER_ID;
  private static final UUID RECOMPOSITION_PLAN_ID =
      UUID.fromString("bbbbbbbb-0000-4000-8000-000000000001");
  private static final Instant WEEK_1 = Instant.parse("2026-07-06T08:00:00Z");
  private static final Instant WEEK_2 = Instant.parse("2026-07-13T08:00:00Z");
  private static final String FRUIT_UNCOVERED_TEXT =
      "Con una pieza de fruta. El Excel no dice cuál.";

  @TestConfiguration
  static class FixedClockConfig {
    @Bean
    AtomicReference<Instant> manualItemsInstant() {
      return new AtomicReference<>(WEEK_1);
    }

    @Bean
    @Primary
    Clock manualItemsClock(AtomicReference<Instant> currentInstant) {
      return new Clock() {
        @Override
        public ZoneId getZone() {
          return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
          return this;
        }

        @Override
        public Instant instant() {
          return currentInstant.get();
        }
      };
    }
  }

  @Autowired private ShoppingListService shoppingListService;
  @Autowired private PantryService pantryService;
  @Autowired private PlanActivationService activationService;
  @Autowired private StoreProductRepository storeProductRepository;
  @Autowired private AtomicReference<Instant> currentInstant;

  @BeforeEach
  void setUp() {
    AuthTestSupport.authenticateThreadAsPlaceholderUser();
    currentInstant.set(WEEK_1);
    pantryService.listCurrent().forEach(item -> pantryService.delete(item.foodId()));
    activationService.activate(OWNER, RECOMPOSITION_PLAN_ID);
  }

  @AfterEach
  void tearDown() {
    SecurityContextHolder.clearContext();
  }

  @Test
  void fruitAddedFromUncoveredSurvivesSameWeekRegenerateAndDropsOnWeekChange() {
    ShoppingListView initial = shoppingListService.regenerate();
    assertThat(initial.uncovered())
        .filteredOn(u -> u.text().equals(FRUIT_UNCOVERED_TEXT))
        .hasSize(7);
    assertThat(initial.uncovered()).allMatch(u -> !u.coveredManually());

    ShoppingListView withFruit =
        shoppingListService.addManualItem(
            new AddManualShoppingItem(
                null, null, "Fruta", 7, ShoppingUnit.UD, FRUIT_UNCOVERED_TEXT));

    ShoppingListView.Entry fruitEntry =
        withFruit.items().stream()
            .filter(entry -> entry.origin() == ShoppingListItemOrigin.MANUAL)
            .findFirst()
            .orElseThrow();
    assertThat(fruitEntry.productName()).isEqualTo("Fruta");
    assertThat(fruitEntry.quantity()).isEqualTo(7);
    assertThat(fruitEntry.estimatedCostEur()).isNull();
    assertThat(withFruit.stale()).isFalse();

    List<ShoppingListUncoveredItem> fruitNotices =
        withFruit.uncovered().stream().filter(u -> u.text().equals(FRUIT_UNCOVERED_TEXT)).toList();
    assertThat(fruitNotices).hasSize(7).allMatch(ShoppingListUncoveredItem::coveredManually);
    assertThat(withFruit.uncovered())
        .filteredOn(u -> !u.text().equals(FRUIT_UNCOVERED_TEXT))
        .allMatch(u -> !u.coveredManually());

    // Marcar comprado y regenerar dentro de la misma semana conserva el manual y su aviso.
    shoppingListService.setChecked(fruitEntry.id(), true);
    ShoppingListView regeneratedSameWeek = shoppingListService.regenerate();
    ShoppingListView.Entry surviving =
        regeneratedSameWeek.items().stream()
            .filter(entry -> entry.origin() == ShoppingListItemOrigin.MANUAL)
            .findFirst()
            .orElseThrow();
    assertThat(surviving.productName()).isEqualTo("Fruta");
    assertThat(surviving.quantity()).isEqualTo(7);
    assertThat(surviving.checked()).isTrue();
    assertThat(regeneratedSameWeek.uncovered())
        .filteredOn(u -> u.text().equals(FRUIT_UNCOVERED_TEXT))
        .allMatch(ShoppingListUncoveredItem::coveredManually);

    // Al cambiar de semana, los manuales no se arrastran y el aviso vuelve a quedar sin cubrir.
    currentInstant.set(WEEK_2);
    ShoppingListView nextWeek = shoppingListService.regenerate();
    assertThat(nextWeek.items())
        .noneMatch(entry -> entry.origin() == ShoppingListItemOrigin.MANUAL);
    assertThat(nextWeek.uncovered()).allMatch(u -> !u.coveredManually());
    assertThat(pantryService.listCurrent()).isEmpty();
  }

  @Test
  void storeProductManualAddsToPurchaseBudgetOnlyWhileFreeTextAddsNothing() {
    ShoppingListView baseline = shoppingListService.regenerate();
    BigDecimal baseWeekly = baseline.budget().weeklyEur();
    BigDecimal baseConsumption = baseline.budget().weeklyConsumptionEur();
    int baseOmitted = baseline.budget().consumptionOmittedItems();

    CatalogStoreProduct pricedStoreProduct =
        storeProductRepository.findAll(null).stream()
            .filter(sp -> sp.available() && sp.priceEur() != null && sp.priceEur().signum() > 0)
            .findFirst()
            .orElseThrow();

    ShoppingListView withStoreManual =
        shoppingListService.addManualItem(
            new AddManualShoppingItem(
                pricedStoreProduct.id(), null, null, 2, ShoppingUnit.UD, null));

    BigDecimal expectedDelta = pricedStoreProduct.priceEur().multiply(BigDecimal.valueOf(2));
    assertThat(withStoreManual.budget().weeklyEur())
        .isEqualByComparingTo(baseWeekly.add(expectedDelta));
    assertThat(withStoreManual.budget().weeklyConsumptionEur())
        .isEqualByComparingTo(baseConsumption);
    assertThat(withStoreManual.budget().consumptionOmittedItems()).isEqualTo(baseOmitted);

    ShoppingListView.Entry storeManualEntry =
        withStoreManual.items().stream()
            .filter(entry -> entry.origin() == ShoppingListItemOrigin.MANUAL)
            .findFirst()
            .orElseThrow();
    assertThat(storeManualEntry.catalogued()).isTrue();
    assertThat(storeManualEntry.estimatedCostEur()).isEqualByComparingTo(expectedDelta);

    // Editar cantidad de un manual de tienda recalcula su coste y presupuesto.
    StoredShoppingListItem updatedStore =
        shoppingListService.updateQuantity(storeManualEntry.id(), 3);
    assertThat(updatedStore.item().quantity()).isEqualTo(3);
    assertThat(updatedStore.item().estimatedCostEur())
        .isEqualByComparingTo(pricedStoreProduct.priceEur().multiply(BigDecimal.valueOf(3)));

    // Texto libre no suma en el presupuesto de compra ni en el coste de lo que comes.
    BigDecimal weeklyBeforeFreeText = shoppingListService.currentView().budget().weeklyEur();
    ShoppingListView withFreeText =
        shoppingListService.addManualItem(
            new AddManualShoppingItem(null, null, "Papel de cocina", 2, ShoppingUnit.UD, null));
    assertThat(withFreeText.budget().weeklyEur()).isEqualByComparingTo(weeklyBeforeFreeText);
    assertThat(withFreeText.budget().weeklyConsumptionEur()).isEqualByComparingTo(baseConsumption);
    assertThat(withFreeText.budget().consumptionOmittedItems()).isEqualTo(baseOmitted);

    ShoppingListView.Entry paperEntry =
        withFreeText.items().stream()
            .filter(entry -> "Papel de cocina".equals(entry.productName()))
            .findFirst()
            .orElseThrow();
    StoredShoppingListItem updatedPaper = shoppingListService.updateQuantity(paperEntry.id(), 4);
    assertThat(updatedPaper.item().quantity()).isEqualTo(4);
    assertThat(updatedPaper.item().estimatedCostEur()).isNull();

    shoppingListService.deleteItem(paperEntry.id());
    assertThat(shoppingListService.currentView().items())
        .noneMatch(entry -> entry.id().equals(paperEntry.id()));
  }
}
