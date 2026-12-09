package dev.diegobarrioh.forma.application;

import static org.assertj.core.api.Assertions.assertThat;

import dev.diegobarrioh.forma.bootstrap.LegacyUserBootstrap;
import dev.diegobarrioh.forma.domain.MacroTargets;
import dev.diegobarrioh.forma.domain.MealType;
import dev.diegobarrioh.forma.domain.NutritionDayType;
import dev.diegobarrioh.forma.domain.PlanStatus;
import dev.diegobarrioh.forma.domain.ShoppingCategory;
import dev.diegobarrioh.forma.support.AuthTestSupport;
import java.math.BigDecimal;
import java.util.ArrayList;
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
 * Integración extremo a extremo de los criterios de aceptación de la issue #306 contra H2+Flyway
 * real (incluyendo V75):
 *
 * <ul>
 *   <li>14 raciones de huevo de 120 g con peso por unidad de 60 g (sembrado en V75) piden 3 docenas
 *       ({@code quantity = 3, quantityCalculated = true}).
 *   <li>500 g de batata sin cantidad declarada en catálogo quedan marcados como {@code
 *       quantityCalculated = false} con 1 envase provisional.
 *   <li>500 g de batata con cantidad declarada (0,45 kg por pieza) piden 2 envases ({@code quantity
 *       = 2, quantityCalculated = true}).
 *   <li>Ajustar manualmente la cantidad de un artículo sin calcular lo marca como calculado.
 * </ul>
 */
@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(
    properties =
        "spring.datasource.url=jdbc:h2:mem:shopping_quantity_306_test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1")
class ShoppingListQuantityCalculationIntegrationTest {

  private static final UUID OWNER = LegacyUserBootstrap.PLACEHOLDER_USER_ID;

  @Autowired private ShoppingListService shoppingListService;
  @Autowired private NutritionPlanService planService;
  @Autowired private PlanActivationService activationService;
  @Autowired private StoreProductService storeProductService;
  @Autowired private CatalogFoodService catalogFoodService;

  @BeforeEach
  void authenticate() {
    AuthTestSupport.authenticateThreadAsPlaceholderUser();
  }

  @AfterEach
  void clearAuth() {
    SecurityContextHolder.clearContext();
  }

  @Test
  void eggsByUnitWeightAndBatataWithAndWithoutDeclaredPackageSize() {
    assertThat(catalogFoodService.getById("eggs").unitWeightGrams()).isEqualByComparingTo("60.0");

    // 7 días × 2 raciones de 120 g de huevo = 14 raciones (1680 g) + 500 g de boniato.
    List<PlanDay> days = new ArrayList<>();
    for (int d = 1; d <= 7; d++) {
      List<PlanItem> breakfastItems = new ArrayList<>();
      breakfastItems.add(new PlanItem(null, "eggs", null, null, 120.0, null, false));
      breakfastItems.add(new PlanItem(null, "eggs", null, null, 120.0, null, false));
      if (d == 1) {
        breakfastItems.add(new PlanItem(null, "sweet-potato", null, null, 500.0, null, false));
      }
      days.add(
          new PlanDay(
              null,
              1,
              d,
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
                      breakfastItems))));
    }

    NutritionPlan plan =
        planService.create(
            new NutritionPlan(
                null,
                OWNER,
                "Plan criterios #306",
                null,
                null,
                PlanStatus.DRAFT,
                null,
                null,
                PlanTargets.none(),
                PlanGeneration.byHand(),
                days));
    activationService.activate(OWNER, plan.id());

    // Antes de declarar el envase de la batata: huevos = 3 docenas (calculado), boniato = 1 (sin
    // calcular).
    ShoppingListView beforeBatataPackage = shoppingListService.regenerate();
    Map<String, ShoppingListView.Entry> beforeByName = byName(beforeBatataPackage);

    ShoppingListView.Entry eggsEntry = beforeByName.get("Huevos grandes L");
    assertThat(eggsEntry).isNotNull();
    assertThat(eggsEntry.quantity()).isEqualTo(3);
    assertThat(eggsEntry.quantityCalculated()).isTrue();
    assertThat(eggsEntry.requiredGrams()).isEqualByComparingTo("1680.0");

    ShoppingListView.Entry sweetPotatoBefore = beforeByName.get("Boniato");
    assertThat(sweetPotatoBefore).isNotNull();
    assertThat(sweetPotatoBefore.quantity()).isEqualTo(1);
    assertThat(sweetPotatoBefore.quantityCalculated()).isFalse();

    // Al editar la cantidad a mano, deja de marcarse como sin calcular.
    shoppingListService.updateQuantity(sweetPotatoBefore.id(), 2);
    ShoppingListView afterManualEdit = shoppingListService.currentView();
    assertThat(byName(afterManualEdit).get("Boniato").quantityCalculated()).isTrue();

    // Ahora añadimos la batata de Mercadona con cantidad declarada (Pieza 0.45 kg): 500 g -> 2.
    storeProductService.create(
        new CatalogStoreProduct(
            "mercadona-69239",
            "MERCADONA",
            "Batata",
            "sweet-potato",
            "Pieza 0.45 kg",
            new BigDecimal("1.10"),
            "https://tienda.mercadona.es/product/69239",
            ShoppingCategory.CEREALES_Y_LEGUMBRES,
            null,
            "69239",
            null,
            null,
            null,
            new BigDecimal("0.45"),
            "KG",
            true,
            null,
            null));

    ShoppingListView afterBatataPackage = shoppingListService.regenerate();
    ShoppingListView.Entry batataAfter = byName(afterBatataPackage).get("Batata");
    assertThat(batataAfter).isNotNull();
    assertThat(batataAfter.quantity()).isEqualTo(2);
    assertThat(batataAfter.quantityCalculated()).isTrue();
  }

  private static Map<String, ShoppingListView.Entry> byName(ShoppingListView view) {
    return view.items().stream()
        .collect(Collectors.toMap(ShoppingListView.Entry::productName, e -> e));
  }
}
