package dev.diegobarrioh.forma.application;

import static org.assertj.core.api.Assertions.assertThat;

import dev.diegobarrioh.forma.bootstrap.LegacyUserBootstrap;
import dev.diegobarrioh.forma.domain.MacroTargets;
import dev.diegobarrioh.forma.domain.MealType;
import dev.diegobarrioh.forma.domain.NutritionDayType;
import dev.diegobarrioh.forma.domain.PlanStatus;
import dev.diegobarrioh.forma.domain.ShoppingListSource;
import dev.diegobarrioh.forma.support.AuthTestSupport;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

/**
 * Integración extremo a extremo de los criterios de aceptación de las issues #303 y #322 contra
 * H2+Flyway real:
 *
 * <ul>
 *   <li>Editar el plan, escalar un día con {@link PlanDayScalingService} o activar otro plan marca
 *       la lista como desfasada.
 *   <li>Editar en el catálogo una receta usada por el plan, el peso de una ración, el peso por
 *       unidad o la caducidad de un alimento usado, o el envase del producto elegido la marca como
 *       desfasada.
 *   <li>Editar recetas, alimentos o productos del catálogo que la semana no usa no la marca.
 *   <li>Una lista preexistente sin huella no se marca como desfasada por no tenerla.
 *   <li>Regenerar quita el aviso en todos los casos.
 * </ul>
 */
@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(
    properties =
        "spring.datasource.url=jdbc:h2:mem:shopping_staleness_test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1")
class ShoppingListStalenessIntegrationTest {

  private static final UUID OWNER = LegacyUserBootstrap.PLACEHOLDER_USER_ID;

  @Autowired private ShoppingListService shoppingListService;
  @Autowired private NutritionPlanService planService;
  @Autowired private PlanActivationService activationService;
  @Autowired private PlanDayScalingService scalingService;
  @Autowired private RecipeService recipeService;
  @Autowired private FoodServingRepository foodServingRepository;
  @Autowired private CatalogFoodService catalogFoodService;
  @Autowired private StoreProductService storeProductService;
  @Autowired private ShoppingProductRepository shoppingProductRepository;
  @Autowired private JdbcTemplate jdbcTemplate;

  @BeforeEach
  void authenticate() {
    AuthTestSupport.authenticateThreadAsPlaceholderUser();
  }

  @AfterEach
  void clearAuth() {
    SecurityContextHolder.clearContext();
  }

  @Test
  void editingScalingOrSwitchingActivePlanMarksListStaleAndRegenerateClearsIt() throws Exception {
    NutritionPlan planA = planService.create(samplePlan("Plan Alfa", 80.0));
    activationService.activate(OWNER, planA.id());

    ShoppingListView generated = shoppingListService.regenerate();
    assertThat(generated.source()).isEqualTo(ShoppingListSource.PLAN);
    assertThat(generated.sourcePlanId()).isEqualTo(planA.id());
    assertThat(generated.sourcePlanName()).isEqualTo("Plan Alfa");
    assertThat(generated.stale()).isFalse();

    // 1. Editar el plan activo tras generar la lista -> stale = true.
    pauseMillisecond();
    planService.update(OWNER, planA.id(), samplePlan("Plan Alfa", 120.0));
    assertThat(shoppingListService.currentView().stale()).isTrue();

    // Regenerar quita el aviso.
    pauseMillisecond();
    assertThat(shoppingListService.regenerate().stale()).isFalse();

    // 2. Escalar un día del plan activo -> stale = true.
    pauseMillisecond();
    scalingService.scaleDayToTarget(OWNER, planA.id(), 1, 1, 600);
    assertThat(shoppingListService.currentView().stale()).isTrue();

    // Regenerar quita el aviso.
    pauseMillisecond();
    assertThat(shoppingListService.regenerate().stale()).isFalse();

    // 3. Activar otro plan -> stale = true y el subtítulo sigue nombrando el plan original.
    NutritionPlan planB = planService.create(samplePlan("Plan Beta", 100.0));
    pauseMillisecond();
    activationService.activate(OWNER, planB.id());

    ShoppingListView afterSwitch = shoppingListService.currentView();
    assertThat(afterSwitch.stale()).isTrue();
    assertThat(afterSwitch.source()).isEqualTo(ShoppingListSource.PLAN);
    assertThat(afterSwitch.sourcePlanId()).isEqualTo(planA.id());
    assertThat(afterSwitch.sourcePlanName()).isEqualTo("Plan Alfa");

    // Regenerar adopta el nuevo plan y quita el aviso.
    pauseMillisecond();
    ShoppingListView afterRegenerate = shoppingListService.regenerate();
    assertThat(afterRegenerate.stale()).isFalse();
    assertThat(afterRegenerate.source()).isEqualTo(ShoppingListSource.PLAN);
    assertThat(afterRegenerate.sourcePlanId()).isEqualTo(planB.id());
    assertThat(afterRegenerate.sourcePlanName()).isEqualTo("Plan Beta");
  }

  @Test
  void catalogChangesUsedByTheWeekMarkListStaleUnrelatedChangesDoNotAndRegenerateClearsIt() {
    String usedRecipeId = "receta-usada-322";
    String unusedRecipeId = "receta-ajena-322";
    String servingId = "serving-banana-322";

    recipeService.create(
        new Recipe(
            usedRecipeId,
            "Tortilla usada 322",
            1,
            null,
            true,
            List.of(
                new RecipeIngredient("oats", new BigDecimal("80.0"), 0),
                new RecipeIngredient("eggs", new BigDecimal("180.0"), 1)),
            null,
            null));
    recipeService.create(
        new Recipe(
            unusedRecipeId,
            "Ensalada ajena 322",
            1,
            null,
            true,
            List.of(new RecipeIngredient("rice", new BigDecimal("100.0"), 0)),
            null,
            null));
    foodServingRepository.save(
        new FoodServing(servingId, "banana", "Mediano 322", new BigDecimal("120.0"), false, 99));

    NutritionPlan plan =
        planService.create(
            planWithItems(
                "Plan catálogo #322",
                List.of(
                    new PlanItem(null, null, usedRecipeId, null, 2.0, null, false),
                    new PlanItem(null, "banana", null, servingId, 1.0, null, false))));
    activationService.activate(OWNER, plan.id());

    ShoppingListView initial = shoppingListService.regenerate();
    assertThat(initial.stale()).isFalse();

    // 1. Cambiar los gramos de un ingrediente de una receta usada por el plan -> stale = true.
    recipeService.update(
        usedRecipeId,
        new Recipe(
            usedRecipeId,
            "Tortilla usada 322",
            1,
            null,
            true,
            List.of(
                new RecipeIngredient("oats", new BigDecimal("110.0"), 0),
                new RecipeIngredient("eggs", new BigDecimal("180.0"), 1)),
            null,
            null));
    assertThat(shoppingListService.currentView().stale()).isTrue();
    assertThat(shoppingListService.regenerate().stale()).isFalse();

    // 2. Cambiar el peso de una ración (food_serving) usada por el plan -> stale = true.
    foodServingRepository.save(
        new FoodServing(servingId, "banana", "Mediano 322", new BigDecimal("150.0"), false, 99));
    assertThat(shoppingListService.currentView().stale()).isTrue();
    assertThat(shoppingListService.regenerate().stale()).isFalse();

    // 3. Cambiar el peso por unidad de un alimento usado (eggs) -> stale = true.
    CatalogFood eggsBefore = catalogFoodService.getById("eggs");
    catalogFoodService.update(
        "eggs",
        withUnitWeightAndShelfLife(
            eggsBefore,
            new BigDecimal("52.0"),
            eggsBefore.shelfLifeDays(),
            eggsBefore.nonPerishable()));
    assertThat(shoppingListService.currentView().stale()).isTrue();
    assertThat(shoppingListService.regenerate().stale()).isFalse();

    // 4. Cambiar la caducidad de un alimento usado (eggs) -> stale = true.
    CatalogFood eggsCurrent = catalogFoodService.getById("eggs");
    catalogFoodService.update(
        "eggs", withUnitWeightAndShelfLife(eggsCurrent, eggsCurrent.unitWeightGrams(), 10, false));
    assertThat(shoppingListService.currentView().stale()).isTrue();
    assertThat(shoppingListService.regenerate().stale()).isFalse();

    // 5. Cambiar el envase del producto de tienda elegido para oats -> stale = true.
    String chosenOatsProductId =
        shoppingListService.currentView().items().stream()
            .filter(entry -> "oats".equals(entry.foodId()))
            .findFirst()
            .orElseThrow()
            .productId();
    String chosenOatsStoreId =
        shoppingProductRepository.findAllByOwner(OWNER).stream()
            .filter(sp -> sp.id().equals(chosenOatsProductId))
            .map(sp -> sp.product().storeProductId())
            .filter(id -> id != null)
            .findFirst()
            .orElse(chosenOatsProductId);
    CatalogStoreProduct oatsStore = storeProductService.getById(chosenOatsStoreId);
    storeProductService.update(oatsStore.id(), withPackage(oatsStore, new BigDecimal("750"), "G"));
    assertThat(shoppingListService.currentView().stale()).isTrue();
    assertThat(shoppingListService.regenerate().stale()).isFalse();

    // 6. Cambiar algo del catálogo que la semana NO usa -> NO marca la lista como desfasada.
    recipeService.update(
        unusedRecipeId,
        new Recipe(
            unusedRecipeId,
            "Ensalada ajena 322",
            1,
            null,
            true,
            List.of(new RecipeIngredient("rice", new BigDecimal("250.0"), 0)),
            null,
            null));
    CatalogFood riceBefore = catalogFoodService.getById("rice");
    catalogFoodService.update(
        "rice", withUnitWeightAndShelfLife(riceBefore, new BigDecimal("40.0"), 365, false));
    CatalogStoreProduct riceStore =
        storeProductService.findAll(null).stream()
            .filter(sp -> "rice".equals(sp.foodId()) && sp.available())
            .findFirst()
            .orElseThrow();
    storeProductService.update(riceStore.id(), withPackage(riceStore, new BigDecimal("2"), "KG"));
    assertThat(shoppingListService.currentView().stale()).isFalse();

    // 7. Una lista preexistente sin huella (NULL) NO se marca como desfasada por no tenerla.
    jdbcTemplate.update(
        "UPDATE shopping_lists SET catalog_fingerprint = NULL WHERE user_id = ? AND status = 'ACTIVE'",
        OWNER);
    recipeService.update(
        usedRecipeId,
        new Recipe(
            usedRecipeId,
            "Tortilla usada 322",
            1,
            null,
            true,
            List.of(
                new RecipeIngredient("oats", new BigDecimal("140.0"), 0),
                new RecipeIngredient("eggs", new BigDecimal("180.0"), 1)),
            null,
            null));
    assertThat(shoppingListService.currentView().stale()).isFalse();
  }

  private static CatalogFood withUnitWeightAndShelfLife(
      CatalogFood food, BigDecimal unitWeightGrams, Integer shelfLifeDays, boolean nonPerishable) {
    return new CatalogFood(
        food.id(),
        food.name(),
        food.servingSizeG(),
        food.kcal(),
        food.proteinG(),
        food.carbsG(),
        food.fatG(),
        food.fiberG(),
        food.sugarsG(),
        food.sodiumMg(),
        food.saturatedFatG(),
        food.foodGroupId(),
        food.primaryMacro(),
        food.preparation(),
        unitWeightGrams,
        shelfLifeDays,
        nonPerishable);
  }

  private static CatalogStoreProduct withPackage(
      CatalogStoreProduct sp, BigDecimal packageAmount, String packageUnit) {
    return new CatalogStoreProduct(
        sp.id(),
        sp.store(),
        sp.name(),
        sp.foodId(),
        packageAmount + " " + packageUnit,
        sp.priceEur(),
        sp.url(),
        sp.category(),
        sp.notes(),
        sp.externalId(),
        sp.imageUrl(),
        sp.storeCategoryId(),
        sp.ean(),
        packageAmount,
        packageUnit,
        sp.available(),
        sp.lastSyncedAt(),
        sp.brand());
  }

  private static NutritionPlan samplePlan(String name, double oatsGrams) {
    return planWithItems(
        name, List.of(new PlanItem(null, "oats", null, null, oatsGrams, null, false)));
  }

  private static NutritionPlan planWithItems(String name, List<PlanItem> breakfastItems) {
    return new NutritionPlan(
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
        List.of(
            new PlanDay(
                null,
                1,
                1,
                NutritionDayType.RUNNING,
                new MacroTargets(500, null, null, null),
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
                        breakfastItems)))));
  }

  /** Garantiza avance de reloj de microsegundos entre escrituras consecutivas en el mismo test. */
  private static void pauseMillisecond() throws InterruptedException {
    Thread.sleep(2);
  }
}
