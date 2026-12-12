package dev.diegobarrioh.forma.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Domain unit tests for {@link ShoppingList} and {@link ShoppingListItem} (FOR-37, FOR-108):
 * creation, check/uncheck, the constrained status, empty-list validity, item validation, and the
 * FOR-108 {@code unit}/{@code servings}/{@code generatedAt} fields.
 */
class ShoppingListTest {

  private static final Instant GENERATED_AT = Instant.parse("2026-07-06T08:00:00Z");

  private static ShoppingListItem item(String productId, boolean checked) {
    return new ShoppingListItem(
        productId, 2, new BigDecimal("3.90"), checked, ShoppingUnit.UD, null);
  }

  @Test
  void createsAListWithItemsReferencingProducts() {
    ShoppingList list =
        new ShoppingList(
            LocalDate.of(2026, 7, 6),
            ShoppingListStatus.ACTIVE,
            List.of(item("p1", false), item("p2", true)),
            "Semana",
            GENERATED_AT);

    assertThat(list.status()).isEqualTo(ShoppingListStatus.ACTIVE);
    assertThat(list.items()).hasSize(2);
    assertThat(list.items().get(0).productId()).isEqualTo("p1");
    assertThat(list.generatedAt()).isEqualTo(GENERATED_AT);
  }

  @Test
  void anEmptyListIsValid() {
    ShoppingList empty =
        new ShoppingList(
            LocalDate.of(2026, 7, 6), ShoppingListStatus.DRAFT, List.of(), null, GENERATED_AT);

    assertThat(empty.items()).isEmpty();
  }

  @Test
  void rejectsMissingGeneratedAt() {
    assertThatThrownBy(
            () ->
                new ShoppingList(
                    LocalDate.of(2026, 7, 6), ShoppingListStatus.DRAFT, List.of(), null, null))
        .isInstanceOf(NullPointerException.class)
        .hasMessageContaining("generatedAt");
  }

  @Test
  void statusIsConstrained() {
    assertThat(ShoppingListStatus.values())
        .containsExactlyInAnyOrder(
            ShoppingListStatus.DRAFT, ShoppingListStatus.ACTIVE, ShoppingListStatus.DONE);
  }

  @Test
  void itemCanBeCheckedAndUnchecked() {
    ShoppingListItem unchecked = item("p1", false);

    assertThat(unchecked.withChecked(true).checked()).isTrue();
    assertThat(unchecked.withChecked(true).withChecked(false).checked()).isFalse();
    // The original is unchanged (immutable record).
    assertThat(unchecked.checked()).isFalse();
  }

  @Test
  void withCheckedPreservesUnitAndServings() {
    ShoppingListItem withServings =
        new ShoppingListItem("p1", 2, new BigDecimal("3.90"), false, ShoppingUnit.PAQUETE, 4);

    ShoppingListItem toggled = withServings.withChecked(true);

    assertThat(toggled.unit()).isEqualTo(ShoppingUnit.PAQUETE);
    assertThat(toggled.servings()).isEqualTo(4);
    assertThat(toggled.checked()).isTrue();
  }

  @Test
  void defaultsUnitToUdWhenAbsent() {
    ShoppingListItem noUnit =
        new ShoppingListItem("p1", 2, new BigDecimal("3.90"), false, null, null);

    assertThat(noUnit.unit()).isEqualTo(ShoppingUnit.UD);
  }

  @Test
  void servingsIsNullWhenNotApplicable() {
    ShoppingListItem nonFood =
        new ShoppingListItem("p1", 1, BigDecimal.ONE, false, ShoppingUnit.UD, null);

    assertThat(nonFood.servings()).isNull();
  }

  @Nested
  class ItemValidation {

    @Test
    void rejectsBlankProductId() {
      assertThatThrownBy(
              () -> new ShoppingListItem(" ", 1, BigDecimal.ONE, false, ShoppingUnit.UD, null))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("productId");
    }

    @Test
    void rejectsNonPositiveQuantity() {
      assertThatThrownBy(
              () -> new ShoppingListItem("p1", 0, BigDecimal.ONE, false, ShoppingUnit.UD, null))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("quantity");
    }

    @Test
    void allowsZeroQuantityWhenCoveredByPantry() {
      ShoppingListItem covered =
          new ShoppingListItem(
              "p1",
              0,
              BigDecimal.ZERO,
              false,
              ShoppingUnit.UD,
              3,
              List.of(
                  new ShoppingListItemUse(
                      DayOfWeek.MONDAY,
                      MealType.BREAKFAST,
                      "Desayuno",
                      null,
                      new BigDecimal("190"))),
              true,
              "whey-protein",
              new BigDecimal("190"));

      assertThat(covered.isCoveredByPantry()).isTrue();
      assertThat(covered.quantity()).isZero();
      assertThat(covered.foodId()).isEqualTo("whey-protein");
      assertThat(covered.pantryDeductedGrams()).isEqualByComparingTo("190.0");
      assertThat(covered.withChecked(false).isCoveredByPantry()).isTrue();
    }

    @Test
    void rejectsNegativeCost() {
      assertThatThrownBy(
              () ->
                  new ShoppingListItem(
                      "p1", 1, new BigDecimal("-1.00"), false, ShoppingUnit.UD, null))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("estimatedCostEur");
    }

    @Test
    void rejectsNonPositiveServingsWhenPresent() {
      assertThatThrownBy(
              () -> new ShoppingListItem("p1", 1, BigDecimal.ONE, false, ShoppingUnit.UD, 0))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("servings");
    }
  }

  @Nested
  class ItemUses {

    @Test
    void computesRequiredGramsAsExactSumOfUses() {
      List<ShoppingListItemUse> uses =
          List.of(
              new ShoppingListItemUse(
                  DayOfWeek.MONDAY, MealType.LUNCH, "Comida", null, new BigDecimal("280")),
              new ShoppingListItemUse(
                  DayOfWeek.WEDNESDAY,
                  MealType.LUNCH,
                  "Comida",
                  "Pollo al curry",
                  new BigDecimal("200.5")));
      ShoppingListItem itemWithUses =
          new ShoppingListItem("p1", 1, new BigDecimal("5.50"), false, ShoppingUnit.UD, 2, uses);

      assertThat(itemWithUses.requiredGrams()).isEqualByComparingTo("480.5");
      assertThat(itemWithUses.withChecked(true).uses()).containsExactlyElementsOf(uses);
    }

    @Test
    void itemWithoutUsesHasEmptyUsesAndNullRequiredGrams() {
      ShoppingListItem catalogItem = item("p1", false);

      assertThat(catalogItem.uses()).isEmpty();
      assertThat(catalogItem.requiredGrams()).isNull();
    }

    @Test
    void normalizesBlankDishNameToNullAndTrimsLabels() {
      ShoppingListItemUse use =
          new ShoppingListItemUse(
              DayOfWeek.TUESDAY, MealType.DINNER, "  Cena  ", "   ", new BigDecimal("150"));

      assertThat(use.mealName()).isEqualTo("Cena");
      assertThat(use.dishName()).isNull();
      assertThat(use.grams()).isEqualByComparingTo("150.0");
    }

    @Test
    void rejectsInvalidItemUseArguments() {
      assertThatThrownBy(
              () ->
                  new ShoppingListItemUse(
                      null, MealType.LUNCH, "Comida", null, new BigDecimal("100")))
          .isInstanceOf(NullPointerException.class);
      assertThatThrownBy(
              () ->
                  new ShoppingListItemUse(
                      DayOfWeek.MONDAY, null, "Comida", null, new BigDecimal("100")))
          .isInstanceOf(NullPointerException.class);
      assertThatThrownBy(
              () ->
                  new ShoppingListItemUse(
                      DayOfWeek.MONDAY, MealType.LUNCH, "  ", null, new BigDecimal("100")))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("mealName");
      assertThatThrownBy(
              () ->
                  new ShoppingListItemUse(
                      DayOfWeek.MONDAY, MealType.LUNCH, "Comida", null, BigDecimal.ZERO))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("grams");
      assertThatThrownBy(
              () ->
                  new ShoppingListItemUse(
                      DayOfWeek.MONDAY, MealType.LUNCH, "Comida", null, new BigDecimal("-10")))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("grams");
    }
  }

  @Nested
  class UncoveredItems {

    @Test
    void trimsMealNameAndText() {
      ShoppingListUncoveredItem uncovered =
          new ShoppingListUncoveredItem(
              DayOfWeek.SUNDAY,
              MealType.LUNCH,
              "  Comida  ",
              ShoppingListUncoveredReason.INSTRUCTIONS_ONLY,
              "  Comida libre controlada  ");

      assertThat(uncovered.dayOfWeek()).isEqualTo(DayOfWeek.SUNDAY);
      assertThat(uncovered.mealType()).isEqualTo(MealType.LUNCH);
      assertThat(uncovered.mealName()).isEqualTo("Comida");
      assertThat(uncovered.reason()).isEqualTo(ShoppingListUncoveredReason.INSTRUCTIONS_ONLY);
      assertThat(uncovered.text()).isEqualTo("Comida libre controlada");
    }

    @Test
    void rejectsInvalidUncoveredItemArguments() {
      assertThatThrownBy(
              () ->
                  new ShoppingListUncoveredItem(
                      null,
                      MealType.LUNCH,
                      "Comida",
                      ShoppingListUncoveredReason.INSTRUCTIONS_ONLY,
                      "Texto"))
          .isInstanceOf(NullPointerException.class);
      assertThatThrownBy(
              () ->
                  new ShoppingListUncoveredItem(
                      DayOfWeek.SUNDAY,
                      null,
                      "Comida",
                      ShoppingListUncoveredReason.INSTRUCTIONS_ONLY,
                      "Texto"))
          .isInstanceOf(NullPointerException.class);
      assertThatThrownBy(
              () ->
                  new ShoppingListUncoveredItem(
                      DayOfWeek.SUNDAY,
                      MealType.LUNCH,
                      "  ",
                      ShoppingListUncoveredReason.INSTRUCTIONS_ONLY,
                      "Texto"))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("mealName");
      assertThatThrownBy(
              () ->
                  new ShoppingListUncoveredItem(
                      DayOfWeek.SUNDAY, MealType.LUNCH, "Comida", null, "Texto"))
          .isInstanceOf(NullPointerException.class);
      assertThatThrownBy(
              () ->
                  new ShoppingListUncoveredItem(
                      DayOfWeek.SUNDAY,
                      MealType.LUNCH,
                      "Comida",
                      ShoppingListUncoveredReason.UNRESOLVED,
                      "   "))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("text");
    }

    @Test
    void manualItemsEnforceIdentityOriginAndQuantityInvariants() {
      ShoppingListItem freeText =
          ShoppingListItem.manualText("  Papel de cocina  ", 2, ShoppingUnit.UD, "  Fruta  ");
      assertThat(freeText.isManual()).isTrue();
      assertThat(freeText.productId()).isNull();
      assertThat(freeText.customName()).isEqualTo("Papel de cocina");
      assertThat(freeText.estimatedCostEur()).isNull();
      assertThat(freeText.uncoveredText()).isEqualTo("Fruta");
      assertThat(freeText.withChecked(true).checked()).isTrue();
      assertThat(freeText.withChecked(true).customName()).isEqualTo("Papel de cocina");

      ShoppingListItem productBacked =
          ShoppingListItem.manualProduct(
              "p1", "oats", 3, new BigDecimal("5.85"), ShoppingUnit.UD, null);
      assertThat(productBacked.isManual()).isTrue();
      assertThat(productBacked.productId()).isEqualTo("p1");
      assertThat(productBacked.customName()).isNull();

      assertThatThrownBy(() -> ShoppingListItem.manualText("   ", 1, ShoppingUnit.UD, null))
          .isInstanceOf(IllegalArgumentException.class);
      assertThatThrownBy(() -> ShoppingListItem.manualText("Papel", 0, ShoppingUnit.UD, null))
          .isInstanceOf(IllegalArgumentException.class);
      assertThatThrownBy(
              () ->
                  new ShoppingListItem(
                      "p1",
                      1,
                      null,
                      false,
                      ShoppingUnit.UD,
                      null,
                      List.of(),
                      true,
                      null,
                      BigDecimal.ZERO,
                      ShoppingListItemOrigin.MANUAL,
                      "Duplicado",
                      null))
          .isInstanceOf(IllegalArgumentException.class);
      assertThatThrownBy(
              () ->
                  new ShoppingListItem(
                      "p1",
                      1,
                      null,
                      false,
                      ShoppingUnit.UD,
                      null,
                      List.of(),
                      true,
                      null,
                      BigDecimal.ZERO,
                      ShoppingListItemOrigin.PLAN,
                      "No permitido",
                      null))
          .isInstanceOf(IllegalArgumentException.class);
    }
  }
}
