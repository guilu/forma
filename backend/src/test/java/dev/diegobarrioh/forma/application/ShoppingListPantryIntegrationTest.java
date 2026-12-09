package dev.diegobarrioh.forma.application;

import static org.assertj.core.api.Assertions.assertThat;

import dev.diegobarrioh.forma.bootstrap.LegacyUserBootstrap;
import dev.diegobarrioh.forma.domain.MacroTargets;
import dev.diegobarrioh.forma.domain.MealType;
import dev.diegobarrioh.forma.domain.NutritionDayType;
import dev.diegobarrioh.forma.domain.PantryItemSource;
import dev.diegobarrioh.forma.domain.PlanStatus;
import dev.diegobarrioh.forma.support.AuthTestSupport;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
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
 * Integración extremo a extremo de los criterios de aceptación de la issue #307 contra H2+Flyway
 * real (incluyendo V76) con un {@link Clock} controlado semana a semana:
 *
 * <ul>
 *   <li>Whey (bote 1 kg, no caduca, plan 190 g/semana): marcado comprado en la semana 1, las
 *       semanas 2..5 quedan cubiertas por la despensa con usos visibles y 0 € en compra semanal
 *       (pero su coste real en {@code weeklyConsumptionEur}); en la semana 6 (50 g en despensa)
 *       vuelve a pedir 1 bote.
 *   <li>Ensalada (bolsa 250 g, caduca en 5 días, plan 150 g/semana): el sobrante de la semana 1
 *       está caducado al empezar la semana 2 y no se descuenta.
 *   <li>Huevos (12 uds × 60 g = 720 g, 21 días): sobrante en UD calculado con {@code
 *       unit_weight_grams} (#306).
 *   <li>Artículo sin calcular ({@code quantityCalculated = false}) y alimento con caducidad sin
 *       definir no generan sobrante.
 *   <li>Idempotencia: regenerar dos veces en la misma semana da el mismo resultado y no descuenta
 *       ni suma dos veces.
 *   <li>Corrección manual: el usuario ajusta la despensa y al regenerar en la misma semana se
 *       aplica inmediatamente.
 * </ul>
 */
@SpringBootTest
@ActiveProfiles("test")
@Import(ShoppingListPantryIntegrationTest.ControllableClockConfig.class)
@TestPropertySource(
    properties =
        "spring.datasource.url=jdbc:h2:mem:shopping_pantry_307_test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1")
class ShoppingListPantryIntegrationTest {

  private static final UUID OWNER = LegacyUserBootstrap.PLACEHOLDER_USER_ID;

  @TestConfiguration
  static class ControllableClockConfig {
    @Bean
    @Primary
    MutableClock testClock() {
      return new MutableClock(Instant.parse("2026-07-06T08:00:00Z"));
    }
  }

  static final class MutableClock extends Clock {
    private final AtomicReference<Instant> current;

    MutableClock(Instant initial) {
      this.current = new AtomicReference<>(initial);
    }

    void setInstant(Instant next) {
      this.current.set(next);
    }

    void advanceWeeks(int weeks) {
      this.current.updateAndGet(now -> now.plusSeconds(weeks * 7L * 24L * 3600L));
    }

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
      return current.get();
    }
  }

  @Autowired private ShoppingListService shoppingListService;
  @Autowired private PantryService pantryService;
  @Autowired private NutritionPlanService planService;
  @Autowired private PlanActivationService activationService;
  @Autowired private CatalogFoodService catalogFoodService;
  @Autowired private MutableClock clock;

  @BeforeEach
  void authenticate() {
    AuthTestSupport.authenticateThreadAsPlaceholderUser();
    clock.setInstant(Instant.parse("2026-07-06T08:00:00Z"));
    // Cada test empieza con la despensa vacía del propietario (solo sus filas, no la tabla).
    pantryService.listCurrent().forEach(item -> pantryService.delete(item.foodId()));
  }

  @AfterEach
  void clearAuth() {
    SecurityContextHolder.clearContext();
  }

  @Test
  void wheyMultiWeekCarryoverSaladExpiryIdempotencyAndDualBudget() {
    // Alimento extra sin caducidad configurada (conservador: nunca se arrastra).
    catalogFoodService.create(
        new CatalogFood(
            "unknown-shelf-food",
            "Alimento sin caducidad definida",
            null,
            100,
            BigDecimal.TEN,
            BigDecimal.TEN,
            BigDecimal.ONE,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            false));

    // Plan semanal fijo:
    // - whey-protein: 190 g/semana (envase 1 kg = 1000 g, no caduca)
    // - salad: 150 g/semana (bolsa 250 g, caduca en 5 días)
    // - eggs: 480 g/semana (12 uds × 60 g = 720 g, caduca en 21 días) -> sobran 240 g
    // - sweet-potato: 500 g/semana (sin cantidad declarada en catálogo -> sin calcular)
    // - unknown-shelf-food: 100 g/semana (sin caducidad ni producto)
    NutritionPlan plan = createWeeklyPlan();
    activationService.activate(OWNER, plan.id());

    // --- SEMANA 1 (2026-07-06) ---
    ShoppingListView w1 = shoppingListService.regenerate();
    Map<String, ShoppingListView.Entry> w1ByFood = byFoodId(w1);

    assertThat(w1.weekStartDate()).isEqualTo(LocalDate.of(2026, 7, 6));
    assertThat(w1ByFood.get("whey-protein").quantity()).isEqualTo(1);
    assertThat(w1ByFood.get("whey-protein").coveredByPantry()).isFalse();
    assertThat(w1ByFood.get("salad").quantity()).isEqualTo(1);
    assertThat(w1ByFood.get("eggs").quantity()).isEqualTo(1);
    assertThat(w1ByFood.get("sweet-potato").quantityCalculated()).isFalse();
    assertThat(w1.budget().weeklyConsumptionEur()).isNotNull();
    assertThat(w1.budget().consumptionOmittedItems()).isEqualTo(2);

    // El usuario marca como comprados todos los artículos de la semana 1.
    for (ShoppingListView.Entry entry : w1.items()) {
      shoppingListService.setChecked(entry.id(), true);
    }

    // --- SEMANA 2 (2026-07-13) ---
    clock.advanceWeeks(1);
    ShoppingListView w2First = shoppingListService.regenerate();
    Map<String, ShoppingListView.Entry> w2ByFood = byFoodId(w2First);

    // Whey: 1000 - 190 = 810 g en despensa -> cubierto por la despensa, usos visibles, 0 € compra.
    ShoppingListView.Entry w2Whey = w2ByFood.get("whey-protein");
    assertThat(w2Whey.quantity()).isZero();
    assertThat(w2Whey.coveredByPantry()).isTrue();
    assertThat(w2Whey.pantryDeductedGrams()).isEqualByComparingTo("190.0");
    assertThat(w2Whey.uses()).isNotEmpty();
    assertThat(w2Whey.estimatedCostEur()).isEqualByComparingTo("0.00");

    // Ensalada: sobraron 100 g pero caducó el 11 jul (< 13 jul) -> NO se descuenta.
    ShoppingListView.Entry w2Salad = w2ByFood.get("salad");
    assertThat(w2Salad.quantity()).isEqualTo(1);
    assertThat(w2Salad.coveredByPantry()).isFalse();
    assertThat(w2Salad.pantryDeductedGrams()).isEqualByComparingTo("0.0");

    // Huevos (UD con peso 60 g): 720 - 480 = 240 g en despensa (caduca 27 jul).
    // Semana 2 pide 480 - 240 = 240 g -> 1 docena, mostrando 240 g descontados.
    ShoppingListView.Entry w2Eggs = w2ByFood.get("eggs");
    assertThat(w2Eggs.quantity()).isEqualTo(1);
    assertThat(w2Eggs.pantryDeductedGrams()).isEqualByComparingTo("240.0");

    // Sin calcular y sin duración no generan despensa.
    Map<String, PantryItemView> w2Pantry = pantryByFoodId();
    assertThat(w2Pantry).containsKeys("whey-protein", "eggs");
    assertThat(w2Pantry).doesNotContainKeys("salad", "sweet-potato", "unknown-shelf-food");
    assertThat(w2Pantry.get("whey-protein").grams()).isEqualByComparingTo("810.0");
    assertThat(w2Pantry.get("whey-protein").source()).isEqualTo(PantryItemSource.AUTO);
    assertThat(w2Pantry.get("eggs").grams()).isEqualByComparingTo("240.0");

    // Presupuesto dual: en semana 2 la compra baja (sin whey), el coste de lo que comes se mantiene
    // igual que en semana 1.
    assertThat(w2First.budget().weeklyEur()).isLessThan(w1.budget().weeklyEur());
    assertThat(w2First.budget().weeklyConsumptionEur())
        .isEqualByComparingTo(w1.budget().weeklyConsumptionEur());

    // --- IDEMPOTENCIA EN SEMANA 2 ---
    ShoppingListView w2Second = shoppingListService.regenerate();
    assertThat(pantryByFoodId().get("whey-protein").grams()).isEqualByComparingTo("810.0");
    assertThat(byFoodId(w2Second).get("whey-protein").quantity()).isZero();
    assertThat(byFoodId(w2Second).get("whey-protein").pantryDeductedGrams())
        .isEqualByComparingTo("190.0");
    assertThat(w2Second.budget().weeklyEur()).isEqualByComparingTo(w2First.budget().weeklyEur());

    // --- SEMANAS 3, 4 Y 5: whey sigue cubierto (620 -> 430 -> 240 g) ---
    for (String expectedGrams : new String[] {"620.0", "430.0", "240.0"}) {
      clock.advanceWeeks(1);
      ShoppingListView nextWeek = shoppingListService.regenerate();
      assertThat(pantryByFoodId().get("whey-protein").grams()).isEqualByComparingTo(expectedGrams);
      ShoppingListView.Entry nextWhey = byFoodId(nextWeek).get("whey-protein");
      assertThat(nextWhey.quantity()).isZero();
      assertThat(nextWhey.coveredByPantry()).isTrue();
    }

    // --- SEMANA 6: quedan 50 g (< 190 g pedidos) -> vuelve a pedir 1 bote ---
    clock.advanceWeeks(1);
    ShoppingListView w6 = shoppingListService.regenerate();
    assertThat(pantryByFoodId().get("whey-protein").grams()).isEqualByComparingTo("50.0");
    ShoppingListView.Entry w6Whey = byFoodId(w6).get("whey-protein");
    assertThat(w6Whey.quantity()).isEqualTo(1);
    assertThat(w6Whey.coveredByPantry()).isFalse();
    assertThat(w6Whey.pantryDeductedGrams()).isEqualByComparingTo("50.0");

    // --- CORRECCIÓN MANUAL EN SEMANA 6 ---
    pantryService.upsertManual("whey-protein", new BigDecimal("500.0"), null);
    ShoppingListView w6AfterManual = shoppingListService.regenerate();
    assertThat(pantryByFoodId().get("whey-protein").source()).isEqualTo(PantryItemSource.MANUAL);
    assertThat(byFoodId(w6AfterManual).get("whey-protein").quantity()).isZero();
    assertThat(byFoodId(w6AfterManual).get("whey-protein").coveredByPantry()).isTrue();
  }

  @Test
  void regeneratingMidWeekKeepsPurchasesAndSkippedWeeksStillConsume() {
    clock.setInstant(Instant.parse("2027-01-04T08:00:00Z"));
    NutritionPlan plan =
        createPlan(
            "Plan whey #307",
            List.of(new PlanItem(null, "whey-protein", null, null, 190.0, null, false)));
    activationService.activate(OWNER, plan.id());

    // Semana del 4 de enero: se compra y marca el bote de whey.
    ShoppingListView first = shoppingListService.regenerate();
    shoppingListService.setChecked(byFoodId(first).get("whey-protein").id(), true);

    // Regenerar a mitad de semana no pierde la compra marcada.
    clock.setInstant(Instant.parse("2027-01-06T18:00:00Z"));
    ShoppingListView midWeek = shoppingListService.regenerate();
    assertThat(byFoodId(midWeek).get("whey-protein").checked()).isTrue();

    // Se saltan dos semanas sin regenerar: al volver, el consumo de las tres semanas transcurridas
    // ya se ha restado (1000 - 3 × 190 = 430 g), no solo el de una.
    clock.setInstant(Instant.parse("2027-01-25T08:00:00Z"));
    ShoppingListView afterGap = shoppingListService.regenerate();
    assertThat(pantryByFoodId().get("whey-protein").grams()).isEqualByComparingTo("430.0");
    assertThat(byFoodId(afterGap).get("whey-protein").coveredByPantry()).isTrue();
  }

  private NutritionPlan createWeeklyPlan() {
    return createPlan(
        "Plan despensa #307",
        List.of(
            new PlanItem(null, "whey-protein", null, null, 190.0, null, false),
            new PlanItem(null, "salad", null, null, 150.0, null, false),
            new PlanItem(null, "eggs", null, null, 480.0, null, false),
            new PlanItem(null, "sweet-potato", null, null, 500.0, null, false),
            new PlanItem(null, "unknown-shelf-food", null, null, 100.0, null, false)));
  }

  /** Plan de una semana con {@code mondayItems} en el desayuno del lunes y el resto vacío. */
  private NutritionPlan createPlan(String name, List<PlanItem> mondayItems) {
    List<PlanDay> days = new ArrayList<>();
    for (int d = 1; d <= 7; d++) {
      List<PlanItem> items = d == 1 ? mondayItems : List.of();
      List<PlanMeal> meals =
          items.isEmpty()
              ? List.of()
              : List.of(
                  new PlanMeal(
                      null,
                      MealType.BREAKFAST,
                      "Desayuno",
                      null,
                      MacroTargets.none(),
                      null,
                      false,
                      items));
      days.add(
          new PlanDay(
              null,
              1,
              d,
              NutritionDayType.STRENGTH,
              new MacroTargets(2200, null, null, null),
              null,
              meals));
    }
    return planService.create(
        new NutritionPlan(
            null,
            OWNER,
            name,
            null,
            null,
            PlanStatus.DRAFT,
            null,
            null,
            PlanTargets.none(),
            PlanGeneration.byHand(),
            days));
  }

  private Map<String, PantryItemView> pantryByFoodId() {
    return pantryService.listCurrent().stream()
        .collect(Collectors.toMap(PantryItemView::foodId, p -> p));
  }

  private static Map<String, ShoppingListView.Entry> byFoodId(ShoppingListView view) {
    return view.items().stream().collect(Collectors.toMap(ShoppingListView.Entry::foodId, e -> e));
  }
}
