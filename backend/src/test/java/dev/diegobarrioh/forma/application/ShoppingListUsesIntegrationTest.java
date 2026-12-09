package dev.diegobarrioh.forma.application;

import static org.assertj.core.api.Assertions.assertThat;

import dev.diegobarrioh.forma.bootstrap.LegacyUserBootstrap;
import dev.diegobarrioh.forma.domain.MacroTargets;
import dev.diegobarrioh.forma.domain.MealType;
import dev.diegobarrioh.forma.domain.NutritionDayType;
import dev.diegobarrioh.forma.domain.PlanStatus;
import dev.diegobarrioh.forma.domain.ShoppingListItemUse;
import dev.diegobarrioh.forma.domain.ShoppingListSource;
import dev.diegobarrioh.forma.support.AuthTestSupport;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

/**
 * Integración extremo a extremo de los criterios de aceptación de la issue #304 contra H2+Flyway
 * real: cada artículo generado desde el plan persiste en qué días, comidas y platos se usa, la suma
 * de los usos coincide exactamente con lo que la semana de Nutrición enseña para cada alimento, y
 * los artículos del catálogo nunca inventan usos.
 */
@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(
    properties =
        "spring.datasource.url=jdbc:h2:mem:shopping_uses_test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1")
class ShoppingListUsesIntegrationTest {

  private static final UUID OWNER = LegacyUserBootstrap.PLACEHOLDER_USER_ID;

  @Autowired private ShoppingListService shoppingListService;
  @Autowired private ShoppingProductRepository productRepository;
  @Autowired private NutritionPlanService planService;
  @Autowired private PlanActivationService activationService;
  @Autowired private NutritionPlanReader nutritionPlanReader;
  @Autowired private Clock clock;

  @BeforeEach
  void authenticate() {
    AuthTestSupport.authenticateThreadAsPlaceholderUser();
  }

  @AfterEach
  void clearAuth() {
    SecurityContextHolder.clearContext();
  }

  @Test
  void sumOfShoppingItemUsesMatchesNutritionWeekTotalsAndPreservesSnapshotWhenPlanChanges()
      throws Exception {
    NutritionPlan plan = planService.create(weekPlanWithDirectFoodsAndRecipes(80.0));
    activationService.activate(OWNER, plan.id());

    LocalDate today = LocalDate.now(clock);
    List<ResolvedDay> nutritionWeek = nutritionPlanReader.weekForDate(OWNER, today);
    Map<String, BigDecimal> nutritionGramsByFood = sumGramsByFood(nutritionWeek);
    assertThat(nutritionGramsByFood).containsKeys("oats", "chicken", "rice", "vegetables");

    ShoppingListView generated = shoppingListService.regenerate();
    assertThat(generated.source()).isEqualTo(ShoppingListSource.PLAN);

    Map<String, String> foodIdByProductId =
        productRepository.findAllByOwner(OWNER).stream()
            .filter(stored -> stored.product().linkedFoodItemId() != null)
            .collect(
                Collectors.toMap(
                    StoredShoppingProduct::id,
                    stored -> stored.product().linkedFoodItemId(),
                    (first, second) -> first));

    Map<String, ShoppingListView.Entry> entryByFoodId = new LinkedHashMap<>();
    for (ShoppingListView.Entry entry : generated.items()) {
      String foodId = foodIdByProductId.getOrDefault(entry.productId(), entry.productId());
      entryByFoodId.put(foodId, entry);
    }

    assertThat(entryByFoodId.keySet())
        .containsExactlyInAnyOrderElementsOf(nutritionGramsByFood.keySet());

    // Criterio de aceptación: la suma de los usos de cada artículo coincide exactamente con lo que
    // la semana de Nutrición enseña para ese alimento.
    nutritionGramsByFood.forEach(
        (foodId, expectedNutritionGrams) -> {
          ShoppingListView.Entry entry = entryByFoodId.get(foodId);
          BigDecimal sumOfUses =
              entry.uses().stream()
                  .map(ShoppingListItemUse::grams)
                  .reduce(BigDecimal.ZERO, BigDecimal::add)
                  .setScale(1, RoundingMode.HALF_UP);
          assertThat(entry.uses()).as("usos de %s", foodId).isNotEmpty();
          assertThat(entry.requiredGrams())
              .as("requiredGrams de %s", foodId)
              .isEqualByComparingTo(expectedNutritionGrams);
          assertThat(sumOfUses)
              .as("suma de usos de %s frente a semana de Nutrición", foodId)
              .isEqualByComparingTo(expectedNutritionGrams);
        });

    // El pollo aparece directo el lunes y dentro de receta («Pollo con arroz y verduras») el
    // miércoles: el uso directo no tiene dishName y el de receta sí.
    ShoppingListView.Entry chicken = entryByFoodId.get("chicken");
    assertThat(chicken.uses())
        .containsExactly(
            new ShoppingListItemUse(
                DayOfWeek.MONDAY, MealType.LUNCH, "Comida", null, new BigDecimal("250.0")),
            new ShoppingListItemUse(
                DayOfWeek.WEDNESDAY,
                MealType.LUNCH,
                "Comida",
                "Pollo con arroz y verduras",
                new BigDecimal("270.0")));

    // La avena aparece directa el lunes y dentro de «Bol de avena y proteína» el viernes.
    ShoppingListView.Entry oats = entryByFoodId.get("oats");
    assertThat(oats.uses())
        .containsExactly(
            new ShoppingListItemUse(
                DayOfWeek.MONDAY, MealType.BREAKFAST, "Desayuno", null, new BigDecimal("80.0")),
            new ShoppingListItemUse(
                DayOfWeek.FRIDAY,
                MealType.BREAKFAST,
                "Desayuno",
                "Bol de avena y proteína",
                new BigDecimal("60.0")));

    // Los usos están guardados al generar, no recalculados al leer: si el plan cambia después, la
    // lista queda marcada como stale y conserva los usos que corresponden a la compra generada.
    Thread.sleep(2);
    planService.update(OWNER, plan.id(), weekPlanWithDirectFoodsAndRecipes(150.0));
    ShoppingListView afterPlanEdit = shoppingListService.currentView();
    assertThat(afterPlanEdit.stale()).isTrue();
    ShoppingListView.Entry oatsAfterEdit =
        afterPlanEdit.items().stream()
            .filter(entry -> entry.productId().equals(oats.productId()))
            .findFirst()
            .orElseThrow();
    assertThat(oatsAfterEdit.requiredGrams()).isEqualByComparingTo("140.0");
    assertThat(oatsAfterEdit.uses()).containsExactlyElementsOf(oats.uses());

    // Al archivar el plan activo y regenerar desde el catálogo, ningún artículo inventa usos.
    planService.changeStatus(OWNER, plan.id(), PlanStatus.ARCHIVED);
    ShoppingListView catalogList = shoppingListService.regenerate();
    assertThat(catalogList.source()).isEqualTo(ShoppingListSource.CATALOG);
    assertThat(catalogList.items())
        .isNotEmpty()
        .allSatisfy(
            entry -> {
              assertThat(entry.uses()).isEmpty();
              assertThat(entry.requiredGrams()).isNull();
            });
  }

  private static Map<String, BigDecimal> sumGramsByFood(List<ResolvedDay> days) {
    Map<String, BigDecimal> totals = new LinkedHashMap<>();
    for (ResolvedDay day : days) {
      for (ResolvedMeal meal : day.meals()) {
        for (ResolvedItem item : meal.items()) {
          for (ResolvedItem.IngredientNeed need : item.ingredients()) {
            if (need.foodId() != null && need.grams() > 0) {
              BigDecimal grams = BigDecimal.valueOf(need.grams()).setScale(1, RoundingMode.HALF_UP);
              totals.merge(need.foodId(), grams, BigDecimal::add);
            }
          }
        }
      }
    }
    return totals;
  }

  private static NutritionPlan weekPlanWithDirectFoodsAndRecipes(double mondayOatsGrams) {
    return new NutritionPlan(
        null,
        OWNER,
        "Plan semanal con recetas",
        null,
        null,
        PlanStatus.DRAFT,
        null,
        null,
        PlanTargets.none(),
        PlanGeneration.byHand(),
        List.of(
            new PlanDay(
                null,
                1,
                1,
                NutritionDayType.RUNNING,
                new MacroTargets(2100, null, null, null),
                null,
                List.of(
                    new PlanMeal(
                        null,
                        MealType.BREAKFAST,
                        "Desayuno",
                        null,
                        MacroTargets.none(),
                        null,
                        false,
                        List.of(
                            new PlanItem(null, "oats", null, null, mondayOatsGrams, null, false))),
                    new PlanMeal(
                        null,
                        MealType.LUNCH,
                        "Comida",
                        null,
                        MacroTargets.none(),
                        null,
                        false,
                        List.of(new PlanItem(null, "chicken", null, null, 250.0, null, false))))),
            new PlanDay(
                null,
                1,
                3,
                NutritionDayType.STRENGTH,
                new MacroTargets(2200, null, null, null),
                null,
                List.of(
                    new PlanMeal(
                        null,
                        MealType.LUNCH,
                        "Comida",
                        null,
                        MacroTargets.none(),
                        null,
                        false,
                        List.of(
                            new PlanItem(
                                null, null, "pollo-arroz-verduras", null, 1.5, null, false))))),
            new PlanDay(
                null,
                1,
                5,
                NutritionDayType.REST,
                new MacroTargets(1900, null, null, null),
                null,
                List.of(
                    new PlanMeal(
                        null,
                        MealType.BREAKFAST,
                        "Desayuno",
                        null,
                        MacroTargets.none(),
                        null,
                        false,
                        List.of(
                            new PlanItem(
                                null, null, "bol-avena-proteina", null, 1.0, null, false)))))));
  }
}
