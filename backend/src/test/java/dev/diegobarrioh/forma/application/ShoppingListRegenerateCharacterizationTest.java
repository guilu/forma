package dev.diegobarrioh.forma.application;

import static org.assertj.core.api.Assertions.assertThat;

import dev.diegobarrioh.forma.bootstrap.LegacyUserBootstrap;
import dev.diegobarrioh.forma.domain.ShoppingListItemUse;
import dev.diegobarrioh.forma.domain.ShoppingListUncoveredItem;
import dev.diegobarrioh.forma.support.AuthTestSupport;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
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
 * Test de caracterización de {@link ShoppingListService#regenerate()} sobre el plan sembrado «Dieta
 * semanal — recomposición» (V56), con reloj determinista y base H2 aislada (issue #321).
 *
 * <p>Fija de extremo a extremo la salida actual (artículos, cantidades, costes, usos, avisos no
 * cubiertos, cierre de semana con arrastre a despensa e idempotencia en la misma semana) contra la
 * instantánea {@code fixtures/shopping-recomposition-regenerate-baseline.txt}, para demostrar que
 * la refactorización no cambia nada.
 */
@SpringBootTest
@ActiveProfiles("test")
@Import(ShoppingListRegenerateCharacterizationTest.FixedClockConfig.class)
@TestPropertySource(
    properties =
        "spring.datasource.url=jdbc:h2:mem:shopping_characterization_321;MODE=PostgreSQL;DB_CLOSE_DELAY=-1")
class ShoppingListRegenerateCharacterizationTest {

  private static final UUID OWNER = LegacyUserBootstrap.PLACEHOLDER_USER_ID;
  private static final UUID RECOMPOSITION_PLAN_ID =
      UUID.fromString("bbbbbbbb-0000-4000-8000-000000000001");
  private static final Instant WEEK_1 = Instant.parse("2026-07-06T08:00:00Z");
  private static final Instant WEEK_2 = Instant.parse("2026-07-13T08:00:00Z");
  private static final String BASELINE_RESOURCE =
      "/fixtures/shopping-recomposition-regenerate-baseline.txt";

  @TestConfiguration
  static class FixedClockConfig {
    @Bean
    AtomicReference<Instant> characterizationInstant() {
      return new AtomicReference<>(WEEK_1);
    }

    @Bean
    @Primary
    Clock characterizationClock(AtomicReference<Instant> currentInstant) {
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
  @Autowired private AtomicReference<Instant> currentInstant;

  @BeforeEach
  void setUp() {
    AuthTestSupport.authenticateThreadAsPlaceholderUser();
    currentInstant.set(WEEK_1);
    pantryService.listCurrent().forEach(item -> pantryService.delete(item.foodId()));
  }

  @AfterEach
  void tearDown() {
    SecurityContextHolder.clearContext();
  }

  @Test
  void seededRecompositionPlanProducesIdenticalWeek1Week2CarryoverAndIdempotentRegenerate()
      throws IOException {
    activationService.activate(OWNER, RECOMPOSITION_PLAN_ID);

    ShoppingListView week1 = shoppingListService.regenerate();
    String week1Snapshot = snapshot(week1, pantryService.listCurrent());

    for (ShoppingListView.Entry entry : week1.items()) {
      if (entry.quantity() > 0) {
        shoppingListService.setChecked(entry.id(), true);
      }
    }

    currentInstant.set(WEEK_2);
    ShoppingListView week2First = shoppingListService.regenerate();
    String week2Snapshot = snapshot(week2First, pantryService.listCurrent());

    // Regenerar por segunda vez en la misma semana y releer la vista deben ser idénticos.
    ShoppingListView week2Second = shoppingListService.regenerate();
    assertThat(snapshot(week2Second, pantryService.listCurrent())).isEqualTo(week2Snapshot);
    assertThat(snapshot(shoppingListService.currentView(), pantryService.listCurrent()))
        .isEqualTo(week2Snapshot);

    String actual = "===WEEK1===\n" + week1Snapshot + "===WEEK2===\n" + week2Snapshot;
    assertThat(actual).isEqualTo(loadBaseline());
  }

  private static String loadBaseline() throws IOException {
    try (InputStream stream =
        ShoppingListRegenerateCharacterizationTest.class.getResourceAsStream(BASELINE_RESOURCE)) {
      assertThat(stream).as("baseline resource %s", BASELINE_RESOURCE).isNotNull();
      return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
    }
  }

  private static String snapshot(ShoppingListView view, List<PantryItemView> pantry) {
    StringBuilder out = new StringBuilder();
    out.append("HEADER|")
        .append(view.weekStartDate())
        .append('|')
        .append(view.source())
        .append('|')
        .append(view.sourcePlanId())
        .append('|')
        .append(view.sourcePlanName())
        .append('|')
        .append(view.stale())
        .append('|')
        .append(view.budget().weeklyEur())
        .append('|')
        .append(view.budget().monthlyEur())
        .append('|')
        .append(view.budget().weeklyConsumptionEur())
        .append('|')
        .append(view.budget().consumptionOmittedItems())
        .append('\n');
    view.items().stream()
        .sorted(Comparator.comparing(ShoppingListView.Entry::foodId))
        .forEach(
            e ->
                out.append("ITEM|")
                    .append(e.foodId())
                    .append('|')
                    .append(e.productName())
                    .append('|')
                    .append(e.category())
                    .append("|qty=")
                    .append(e.quantity())
                    .append('|')
                    .append(e.unit())
                    .append("|serv=")
                    .append(e.servings())
                    .append("|cat=")
                    .append(e.catalogued())
                    .append("|unitEur=")
                    .append(e.unitPriceEur())
                    .append("|costEur=")
                    .append(e.estimatedCostEur())
                    .append("|chk=")
                    .append(e.checked())
                    .append("|reqG=")
                    .append(e.requiredGrams())
                    .append("|dedG=")
                    .append(e.pantryDeductedGrams())
                    .append("|cov=")
                    .append(e.coveredByPantry())
                    .append("|calc=")
                    .append(e.quantityCalculated())
                    .append("|avail=")
                    .append(e.productAvailable())
                    .append("|uses=[")
                    .append(formatUses(e.uses()))
                    .append("]\n"));
    for (ShoppingListUncoveredItem u : view.uncovered()) {
      out.append("UNCOVERED|")
          .append(u.dayOfWeek())
          .append('|')
          .append(u.mealType())
          .append('|')
          .append(u.mealName())
          .append('|')
          .append(u.reason())
          .append('|')
          .append(u.text())
          .append('\n');
    }
    pantry.stream()
        .sorted(Comparator.comparing(PantryItemView::foodId))
        .forEach(
            p ->
                out.append("PANTRY|")
                    .append(p.foodId())
                    .append('|')
                    .append(p.grams())
                    .append('|')
                    .append(p.addedOn())
                    .append('|')
                    .append(p.expiresOn())
                    .append('|')
                    .append(p.source())
                    .append('\n'));
    return out.toString();
  }

  private static String formatUses(List<ShoppingListItemUse> uses) {
    return uses.stream()
        .map(
            u ->
                u.dayOfWeek().name().substring(0, 3)
                    + ":"
                    + u.mealType()
                    + ":"
                    + u.mealName()
                    + ":"
                    + (u.dishName() == null ? "-" : u.dishName())
                    + "="
                    + u.grams())
        .collect(Collectors.joining(","));
  }
}
