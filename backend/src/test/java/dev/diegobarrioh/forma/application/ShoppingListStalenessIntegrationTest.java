package dev.diegobarrioh.forma.application;

import static org.assertj.core.api.Assertions.assertThat;

import dev.diegobarrioh.forma.bootstrap.LegacyUserBootstrap;
import dev.diegobarrioh.forma.domain.MacroTargets;
import dev.diegobarrioh.forma.domain.MealType;
import dev.diegobarrioh.forma.domain.NutritionDayType;
import dev.diegobarrioh.forma.domain.PlanStatus;
import dev.diegobarrioh.forma.domain.ShoppingListSource;
import dev.diegobarrioh.forma.support.AuthTestSupport;
import java.util.List;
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
 * Integración extremo a extremo de los criterios de aceptación de la issue #303 contra H2+Flyway
 * real: editar el plan, escalar un día con {@link PlanDayScalingService} o activar otro plan marca
 * la lista como desfasada, y regenerar quita el aviso.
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

  private static NutritionPlan samplePlan(String name, double oatsGrams) {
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
                        List.of(
                            new PlanItem(null, "oats", null, null, oatsGrams, null, false)))))));
  }

  /** Garantiza avance de reloj de microsegundos entre escrituras consecutivas en el mismo test. */
  private static void pauseMillisecond() throws InterruptedException {
    Thread.sleep(2);
  }
}
