package dev.diegobarrioh.forma.application;

import static org.assertj.core.api.Assertions.assertThat;

import dev.diegobarrioh.forma.bootstrap.LegacyUserBootstrap;
import dev.diegobarrioh.forma.domain.MacroTargets;
import dev.diegobarrioh.forma.domain.MealType;
import dev.diegobarrioh.forma.domain.NutritionDayType;
import dev.diegobarrioh.forma.domain.PantryConsumptionSource;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

/**
 * Integración extremo a extremo de los criterios de aceptación de la issue #325 contra H2+Flyway
 * real (incluyendo V80):
 *
 * <ul>
 *   <li>Saltarse una comida del plan con 150 g de pollo deja 150 g más en la despensa al cerrar la
 *       semana que marcarla como hecha (y respeta la caducidad).
 *   <li>Una comida fuera del plan con 200 g de arroz resta 200 g del arroz de la despensa.
 *   <li>Una semana sin registros de comida en el diario (aunque haya agua registrada) da
 *       exactamente el mismo resultado que antes y marca la despensa como {@link
 *       PantryConsumptionSource#PLAN}.
 *   <li>Sigue siendo idempotente al regenerar varias veces en la misma semana.
 * </ul>
 */
@SpringBootTest
@ActiveProfiles("test")
@Import(ShoppingListDiaryPantryIntegrationTest.DiaryClockConfig.class)
@TestPropertySource(
    properties =
        "spring.datasource.url=jdbc:h2:mem:shopping_diary_pantry_325_test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1")
class ShoppingListDiaryPantryIntegrationTest {

  private static final UUID OWNER = LegacyUserBootstrap.PLACEHOLDER_USER_ID;
  private static final LocalDate WEEK_1 = LocalDate.of(2026, 7, 6);
  private static final Instant WEEK_1_MON = Instant.parse("2026-07-06T08:00:00Z");
  private static final Instant WEEK_1_FRI = Instant.parse("2026-07-10T10:00:00Z");
  private static final Instant WEEK_2_MON = Instant.parse("2026-07-13T08:00:00Z");

  @TestConfiguration
  static class DiaryClockConfig {
    @Bean
    AtomicReference<Instant> diaryTestInstant() {
      return new AtomicReference<>(WEEK_1_MON);
    }

    @Bean
    @Primary
    Clock diaryTestClock(AtomicReference<Instant> instant) {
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
          return instant.get();
        }
      };
    }
  }

  @Autowired private ShoppingListService shoppingListService;
  @Autowired private PantryService pantryService;
  @Autowired private NutritionPlanService planService;
  @Autowired private PlanActivationService activationService;
  @Autowired private MealLogService mealLogService;
  @Autowired private HydrationService hydrationService;
  @Autowired private JdbcTemplate jdbcTemplate;
  @Autowired private AtomicReference<Instant> currentInstant;

  @BeforeEach
  void setUp() {
    AuthTestSupport.authenticateThreadAsPlaceholderUser();
    currentInstant.set(WEEK_1_MON);
    cleanOwnerState();
  }

  @AfterEach
  void tearDown() {
    SecurityContextHolder.clearContext();
  }

  @Test
  void skippingPlannedChickenMealLeaves150GramsMoreInPantryThanEatingIt() {
    // Plan semanal con cena de sábado de 150 g de pollo y comida de sábado de 80 g de avena.
    // El pollo caduca en 3 días (V76): comprado/añadido el viernes 10 jul caduca el lunes 13 jul
    // (aún vigente al empezar la semana 2).
    NutritionPlan plan = createChickenAndOatsPlan();
    activationService.activate(OWNER, plan.id());
    PlanDay saturday =
        plan.days().stream().filter(d -> d.dayNumber() == 6).findFirst().orElseThrow();
    UUID saturdayLunchId = saturday.meals().get(0).id();
    UUID saturdayDinnerId = saturday.meals().get(1).id();

    BigDecimal remainingWhenSkipped = runChickenWeek(saturdayLunchId, saturdayDinnerId, false);

    cleanOwnerState();
    BigDecimal remainingWhenEaten = runChickenWeek(saturdayLunchId, saturdayDinnerId, true);

    assertThat(remainingWhenSkipped).isEqualByComparingTo("500.0");
    assertThat(remainingWhenEaten).isEqualByComparingTo("350.0");
    assertThat(remainingWhenSkipped.subtract(remainingWhenEaten)).isEqualByComparingTo("150.0");
  }

  @Test
  void outOfPlanRiceEntryDeducts200GramsFromPantryAndIsIdempotent() {
    // Plan solo con avena (el arroz NO está en el plan, pero hay 500 g de arroz en la despensa).
    NutritionPlan plan = createOatsOnlyPlan();
    activationService.activate(OWNER, plan.id());

    // Semana 1: 500 g de arroz en la despensa antes de empezar la semana.
    currentInstant.set(Instant.parse("2026-07-05T12:00:00Z"));
    pantryService.upsertManual("rice", new BigDecimal("500.0"), LocalDate.of(2026, 7, 5));

    currentInstant.set(WEEK_1_MON);
    ShoppingListView w1 = shoppingListService.regenerate();
    shoppingListService.setChecked(byFoodId(w1).get("oats").id(), true);

    // Miércoles: comida fuera del plan con 200 g de arroz.
    LocalDate wednesday = WEEK_1.plusDays(2);
    currentInstant.set(Instant.parse("2026-07-08T14:00:00Z"));
    mealLogService.log(LogMealCommand.catalogGrams(wednesday, MealType.LUNCH, "rice", 200.0));

    // Lunes semana 2: cierra semana 1 -> arroz pasa de 500 g a 300 g (AUTO, DIARY).
    currentInstant.set(WEEK_2_MON);
    shoppingListService.regenerate();

    PantryItemView riceAfterClose = pantryByFoodId().get("rice");
    assertThat(riceAfterClose).isNotNull();
    assertThat(riceAfterClose.grams()).isEqualByComparingTo("300.0");
    assertThat(riceAfterClose.source()).isEqualTo(PantryItemSource.AUTO);
    assertThat(riceAfterClose.consumptionSource()).isEqualTo(PantryConsumptionSource.DIARY);

    // Idempotencia: regenerar otra vez en semana 2 no vuelve a restar los 200 g.
    shoppingListService.regenerate();
    assertThat(pantryByFoodId().get("rice").grams()).isEqualByComparingTo("300.0");
  }

  @Test
  void weekWithOnlyWaterAndNoMealLogsMatchesPlanBehaviorExactly() {
    NutritionPlan plan = createOatsOnlyPlan();
    activationService.activate(OWNER, plan.id());

    ShoppingListView w1 = shoppingListService.regenerate();
    shoppingListService.setChecked(byFoodId(w1).get("oats").id(), true);

    // El usuario registra agua durante la semana, pero ninguna comida en meal_log_entry.
    hydrationService.log(new LogWaterIntakeCommand(WEEK_1, 1500.0));
    currentInstant.set(Instant.parse("2026-07-08T12:00:00Z"));
    hydrationService.log(new LogWaterIntakeCommand(WEEK_1.plusDays(2), 2000.0));

    // Lunes semana 2: sin comidas en el diario se descuentan los 200 g del plan, igual que antes de
    // #325, y la existencia queda marcada como PLAN.
    currentInstant.set(WEEK_2_MON);
    shoppingListService.regenerate();

    PantryItemView oats = pantryByFoodId().get("oats");
    assertThat(oats).isNotNull();
    assertThat(oats.source()).isEqualTo(PantryItemSource.AUTO);
    assertThat(oats.consumptionSource()).isEqualTo(PantryConsumptionSource.PLAN);
    // Comparar con otra semana sin agua ni registros: exactamente los mismos gramos.
    BigDecimal gramsWithWater = oats.grams();

    cleanOwnerState();
    currentInstant.set(WEEK_1_MON);
    ShoppingListView w1Plain = shoppingListService.regenerate();
    shoppingListService.setChecked(byFoodId(w1Plain).get("oats").id(), true);
    currentInstant.set(WEEK_2_MON);
    shoppingListService.regenerate();

    assertThat(pantryByFoodId().get("oats").grams()).isEqualByComparingTo(gramsWithWater);
  }

  private BigDecimal runChickenWeek(
      UUID saturdayLunchId, UUID saturdayDinnerId, boolean eatChickenDinner) {
    currentInstant.set(WEEK_1_MON);
    shoppingListService.regenerate();

    // Viernes: usuario cuenta 500 g de pollo en nevera (caduca 10 + 3 = 13 jul, vigente el lunes).
    currentInstant.set(WEEK_1_FRI);
    pantryService.upsertManual("chicken", new BigDecimal("500.0"), LocalDate.of(2026, 7, 10));

    // Sábado: registra la comida de avena del plan (así el sábado tiene registros en el diario),
    // y opcionalmente la cena de 150 g de pollo.
    LocalDate saturday = WEEK_1.plusDays(5);
    currentInstant.set(Instant.parse("2026-07-11T21:00:00Z"));
    mealLogService.log(markPlannedMeal(saturday, MealType.LUNCH, "Comida", saturdayLunchId));
    if (eatChickenDinner) {
      mealLogService.log(markPlannedMeal(saturday, MealType.DINNER, "Cena", saturdayDinnerId));
    }

    currentInstant.set(WEEK_2_MON);
    shoppingListService.regenerate();

    PantryItemView chicken = pantryByFoodId().get("chicken");
    assertThat(chicken).isNotNull();
    assertThat(chicken.source()).isEqualTo(PantryItemSource.AUTO);
    assertThat(chicken.consumptionSource()).isEqualTo(PantryConsumptionSource.DIARY);
    return chicken.grams();
  }

  private void cleanOwnerState() {
    pantryService.listCurrent().forEach(item -> pantryService.delete(item.foodId()));
    jdbcTemplate.update("DELETE FROM meal_log_entry WHERE user_id = ?", OWNER);
    jdbcTemplate.update("DELETE FROM water_intake_entry WHERE user_id = ?", OWNER);
    jdbcTemplate.update(
        "DELETE FROM shopping_list_items WHERE shopping_list_id IN"
            + " (SELECT id FROM shopping_lists WHERE user_id = ?)",
        OWNER);
    jdbcTemplate.update("DELETE FROM shopping_lists WHERE user_id = ?", OWNER);
  }

  private NutritionPlan createChickenAndOatsPlan() {
    List<PlanDay> days = new ArrayList<>();
    for (int d = 1; d <= 7; d++) {
      List<PlanMeal> meals =
          d == 6
              ? List.of(
                  planMeal(
                      MealType.LUNCH,
                      "Comida",
                      List.of(new PlanItem(null, "oats", null, null, 80.0, null, false))),
                  planMeal(
                      MealType.DINNER,
                      "Cena",
                      List.of(new PlanItem(null, "chicken", null, null, 150.0, null, false))))
              : List.of();
      days.add(planDay(d, meals));
    }
    return persistPlan("Plan pollo diario #325", days);
  }

  private NutritionPlan createOatsOnlyPlan() {
    List<PlanDay> days = new ArrayList<>();
    for (int d = 1; d <= 7; d++) {
      List<PlanMeal> meals =
          d == 1
              ? List.of(
                  planMeal(
                      MealType.BREAKFAST,
                      "Desayuno",
                      List.of(new PlanItem(null, "oats", null, null, 200.0, null, false))))
              : List.of();
      days.add(planDay(d, meals));
    }
    return persistPlan("Plan avena diario #325", days);
  }

  private NutritionPlan persistPlan(String name, List<PlanDay> days) {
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

  private static PlanDay planDay(int dayNumber, List<PlanMeal> meals) {
    return new PlanDay(
        null,
        1,
        dayNumber,
        NutritionDayType.STRENGTH,
        new MacroTargets(2200, null, null, null),
        null,
        meals);
  }

  private static PlanMeal planMeal(MealType type, String name, List<PlanItem> items) {
    return new PlanMeal(null, type, name, null, MacroTargets.none(), null, false, items);
  }

  private static LogMealCommand markPlannedMeal(
      LocalDate date, MealType type, String name, UUID plannedMealId) {
    return new LogMealCommand(
        date,
        type,
        null,
        null,
        null,
        null,
        name,
        300,
        30.0,
        10.0,
        5.0,
        null,
        null,
        null,
        null,
        plannedMealId);
  }

  private Map<String, PantryItemView> pantryByFoodId() {
    return pantryService.listCurrent().stream()
        .collect(Collectors.toMap(PantryItemView::foodId, p -> p));
  }

  private static Map<String, ShoppingListView.Entry> byFoodId(ShoppingListView view) {
    return view.items().stream().collect(Collectors.toMap(ShoppingListView.Entry::foodId, e -> e));
  }
}
