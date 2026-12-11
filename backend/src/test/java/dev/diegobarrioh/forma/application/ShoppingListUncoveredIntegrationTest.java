package dev.diegobarrioh.forma.application;

import static org.assertj.core.api.Assertions.assertThat;

import dev.diegobarrioh.forma.bootstrap.LegacyUserBootstrap;
import dev.diegobarrioh.forma.domain.MacroTargets;
import dev.diegobarrioh.forma.domain.MealType;
import dev.diegobarrioh.forma.domain.NutritionDayType;
import dev.diegobarrioh.forma.domain.PlanStatus;
import dev.diegobarrioh.forma.domain.ShoppingListSource;
import dev.diegobarrioh.forma.domain.ShoppingListUncoveredItem;
import dev.diegobarrioh.forma.domain.ShoppingListUncoveredReason;
import dev.diegobarrioh.forma.support.AuthTestSupport;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.DayOfWeek;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

/**
 * Integración extremo a extremo de los criterios de aceptación de la issue #305 contra H2+Flyway
 * real:
 *
 * <ul>
 *   <li>Con el plan activo «Dieta semanal — recomposición» (V56), Compra avisa de las 7 piezas de
 *       fruta y de la comida y la cena del domingo, sin convertirlas en artículos ni sumar coste.
 *   <li>Ningún aviso aporta coste al presupuesto semanal o mensual.
 *   <li>Lo no cubierto se guarda con la lista al generar (coherente con {@code stale}) y las listas
 *       del catálogo no llevan bloque de no cubierto.
 * </ul>
 */
@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(
    properties =
        "spring.datasource.url=jdbc:h2:mem:shopping_uncovered_test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1")
class ShoppingListUncoveredIntegrationTest {

  private static final UUID OWNER = LegacyUserBootstrap.PLACEHOLDER_USER_ID;
  private static final UUID RECOMPOSITION_PLAN_ID =
      UUID.fromString("bbbbbbbb-0000-4000-8000-000000000001");

  @Autowired private ShoppingListService shoppingListService;
  @Autowired private ShoppingListRepository shoppingListRepository;
  @Autowired private ShoppingProductRepository shoppingProductRepository;
  @Autowired private ShoppingBudgetService shoppingBudgetService;
  @Autowired private CurrentUserProvider currentUserProvider;
  @Autowired private StoreProductRepository storeProductRepository;
  @Autowired private NutritionPlanService planService;
  @Autowired private PlanActivationService activationService;
  @Autowired private FoodCatalogService foodCatalogService;
  @Autowired private FoodServingRepository foodServingRepository;
  @Autowired private UserProfileService userProfileService;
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
  void activeRecompositionPlanWarnsAboutSevenFruitsAndSundayLunchAndDinnerWithoutAddingCost()
      throws Exception {
    activationService.activate(OWNER, RECOMPOSITION_PLAN_ID);
    ShoppingListView generated = shoppingListService.regenerate();

    assertThat(generated.source()).isEqualTo(ShoppingListSource.PLAN);
    assertThat(generated.sourcePlanName()).isEqualTo("Dieta semanal — recomposición");
    assertThat(generated.stale()).isFalse();

    assertThat(generated.uncovered())
        .containsExactly(
            new ShoppingListUncoveredItem(
                DayOfWeek.MONDAY,
                MealType.SNACK,
                "Merienda",
                ShoppingListUncoveredReason.INSTRUCTIONS_WITH_ITEMS,
                "Con una pieza de fruta. El Excel no dice cuál."),
            new ShoppingListUncoveredItem(
                DayOfWeek.TUESDAY,
                MealType.MID_MORNING,
                "Media mañana",
                ShoppingListUncoveredReason.INSTRUCTIONS_WITH_ITEMS,
                "Con una pieza de fruta. El Excel no dice cuál."),
            new ShoppingListUncoveredItem(
                DayOfWeek.WEDNESDAY,
                MealType.SNACK,
                "Merienda",
                ShoppingListUncoveredReason.INSTRUCTIONS_WITH_ITEMS,
                "Con una pieza de fruta. El Excel no dice cuál."),
            new ShoppingListUncoveredItem(
                DayOfWeek.THURSDAY,
                MealType.SNACK,
                "Merienda",
                ShoppingListUncoveredReason.INSTRUCTIONS_WITH_ITEMS,
                "Con una pieza de fruta. El Excel no dice cuál."),
            new ShoppingListUncoveredItem(
                DayOfWeek.FRIDAY,
                MealType.BREAKFAST,
                "Desayuno",
                ShoppingListUncoveredReason.INSTRUCTIONS_WITH_ITEMS,
                "Con una pieza de fruta. El Excel no dice cuál."),
            new ShoppingListUncoveredItem(
                DayOfWeek.SATURDAY,
                MealType.SNACK,
                "Merienda",
                ShoppingListUncoveredReason.INSTRUCTIONS_WITH_ITEMS,
                "Con una pieza de fruta. El Excel no dice cuál."),
            new ShoppingListUncoveredItem(
                DayOfWeek.SUNDAY,
                MealType.MID_MORNING,
                "Media mañana",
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
                ShoppingListUncoveredReason.INSTRUCTIONS_WITH_ITEMS,
                "Pescado o huevos, a elegir. El Excel ofrece las dos y no elige."));

    // Ningún aviso se convierte en artículo ni aporta coste al presupuesto.
    BigDecimal sumOfItemCosts =
        generated.items().stream()
            .map(ShoppingListView.Entry::estimatedCostEur)
            .filter(cost -> cost != null)
            .reduce(BigDecimal.ZERO, BigDecimal::add);
    assertThat(generated.budget().weeklyEur()).isEqualByComparingTo(sumOfItemCosts);

    // Persisted snapshot: volver a leer devuelve exactamente los mismos avisos.
    ShoppingListView reread = shoppingListService.currentView();
    assertThat(reread.uncovered()).containsExactlyElementsOf(generated.uncovered());

    // Si activamos otro plan sin instrucciones y luego volvemos a regenerar, el presupuesto
    // comparado contra un plan con los mismos alimentos y avisos de texto no varía.
    NutritionPlan cleanPlan = planService.create(simplePlan(null));
    activationService.activate(OWNER, cleanPlan.id());
    ShoppingListView cleanView = shoppingListService.regenerate();
    assertThat(cleanView.uncovered()).isEmpty();

    Thread.sleep(2);
    NutritionPlan planWithNotices =
        planService.create(simplePlan("Con una pieza de fruta. El Excel no dice cuál."));
    activationService.activate(OWNER, planWithNotices.id());
    ShoppingListView noticedView = shoppingListService.regenerate();
    assertThat(noticedView.uncovered()).hasSize(2);
    assertThat(noticedView.items()).hasSameSizeAs(cleanView.items());
    assertThat(noticedView.budget().weeklyEur())
        .isEqualByComparingTo(cleanView.budget().weeklyEur());
    assertThat(noticedView.budget().monthlyEur())
        .isEqualByComparingTo(cleanView.budget().monthlyEur());

    // Al archivar el plan activo y regenerar desde el catálogo, el bloque de no cubierto queda
    // vacío.
    planService.changeStatus(OWNER, planWithNotices.id(), PlanStatus.ARCHIVED);
    ShoppingListView catalogView = shoppingListService.regenerate();
    assertThat(catalogView.source()).isEqualTo(ShoppingListSource.CATALOG);
    assertThat(catalogView.uncovered()).isEmpty();
  }

  @Test
  void deletedRecipeInActivePlanSurfacesAsUncoveredInsteadOfDisappearing() {
    NutritionPlan planWithRecipe =
        planService.create(
            new NutritionPlan(
                null,
                OWNER,
                "Plan con receta borrada",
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
                        3,
                        NutritionDayType.STRENGTH,
                        new MacroTargets(2200, null, null, null),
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
                                List.of(new PlanItem(null, "oats", null, null, 80.0, null, false))),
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
                                        null,
                                        null,
                                        "pollo-arroz-verduras",
                                        null,
                                        1.0,
                                        null,
                                        false))))))));
    activationService.activate(OWNER, planWithRecipe.id());

    // Simula que la receta referenciada por el plan ya no existe en el repositorio: el lector
    // real NutritionPlanReader.resolveRecipe devuelve una línea unresolved que ShoppingListService
    // debe persistir como aviso UNRESOLVED sin desaparecer en silencio ni sumar coste.
    RecipeService deletedRecipeService =
        new RecipeService(
            new RecipeRepository() {
              @Override
              public List<Recipe> findAll() {
                return List.of();
              }

              @Override
              public Optional<Recipe> find(String id) {
                return Optional.empty();
              }

              @Override
              public void save(Recipe recipe) {
                throw new UnsupportedOperationException();
              }

              @Override
              public boolean delete(String id) {
                return false;
              }
            },
            foodCatalogService,
            storeProductRepository);
    NutritionPlanReader readerWithDeletedRecipe =
        new NutritionPlanReader(
            planService,
            foodCatalogService,
            foodServingRepository,
            deletedRecipeService,
            userProfileService,
            clock);
    ShoppingListService serviceWithDeletedRecipe =
        ShoppingListServiceTestBuilder.forUser(
                shoppingListRepository, shoppingProductRepository, currentUserProvider)
            .budgetService(shoppingBudgetService)
            .storeProducts(storeProductRepository)
            .plannedWeek(readerWithDeletedRecipe)
            .foodLookup(foodCatalogService::findById)
            .clock(clock)
            .build();

    ShoppingListView view = serviceWithDeletedRecipe.regenerate();

    assertThat(view.source()).isEqualTo(ShoppingListSource.PLAN);
    assertThat(view.items()).hasSize(1);
    assertThat(view.uncovered())
        .containsExactly(
            new ShoppingListUncoveredItem(
                DayOfWeek.WEDNESDAY,
                MealType.LUNCH,
                "Comida",
                ShoppingListUncoveredReason.UNRESOLVED,
                "Receta no encontrada: pollo-arroz-verduras"));

    BigDecimal itemCost = view.items().get(0).estimatedCostEur();
    assertThat(view.budget().weeklyEur())
        .isEqualByComparingTo(itemCost == null ? BigDecimal.ZERO : itemCost);

    // Persisted in shopping_list_uncovered and survives a fresh read.
    assertThat(serviceWithDeletedRecipe.currentView().uncovered())
        .containsExactlyElementsOf(view.uncovered());
  }

  private static NutritionPlan simplePlan(String snackInstructions) {
    List<PlanMeal> meals =
        snackInstructions == null
            ? List.of(
                new PlanMeal(
                    null,
                    MealType.BREAKFAST,
                    "Desayuno",
                    null,
                    MacroTargets.none(),
                    null,
                    false,
                    List.of(new PlanItem(null, "oats", null, null, 80.0, null, false))))
            : List.of(
                new PlanMeal(
                    null,
                    MealType.BREAKFAST,
                    "Desayuno",
                    null,
                    MacroTargets.none(),
                    snackInstructions,
                    false,
                    List.of(new PlanItem(null, "oats", null, null, 80.0, null, false))),
                new PlanMeal(
                    null,
                    MealType.LUNCH,
                    "Comida",
                    null,
                    MacroTargets.none(),
                    "Comida libre controlada: una proteína, un carbohidrato y una verdura.",
                    false,
                    List.of()));
    return new NutritionPlan(
        null,
        OWNER,
        "Plan de prueba presupuesto",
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
                meals)));
  }
}
