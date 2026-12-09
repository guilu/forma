package dev.diegobarrioh.forma.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

/** Cuántos envases cubren la semana. */
class GroceryQuantityCalculatorTest {

  /** El caso del enunciado: 500 g de avena bastan para una semana que pide 400. */
  @Test
  void onePackageWhenItCoversTheWeek() {
    assertThat(GroceryQuantityCalculator.packagesFor(400, new BigDecimal("500"), "G")).isEqualTo(1);
  }

  /** Y dos cuando no: 560 g no caben en una bolsa de 500, por poco que se pase. */
  @Test
  void roundsUpWhenOnePackageFallsShort() {
    assertThat(GroceryQuantityCalculator.packagesFor(560, new BigDecimal("500"), "G")).isEqualTo(2);
  }

  @Test
  void convertsKilosToGrams() {
    assertThat(GroceryQuantityCalculator.packagesFor(2500, new BigDecimal("1"), "KG")).isEqualTo(3);
  }

  /** Justo al borde no se compra de más: 1000 g son exactamente un kilo. */
  @Test
  void anExactFitIsOnePackage() {
    assertThat(GroceryQuantityCalculator.packagesFor(1000, new BigDecimal("1"), "KG")).isEqualTo(1);
  }

  /** Granel y envases sin peso declarado: una unidad, sin fingir un cálculo. */
  @Test
  void oneUnitWhenTheShopDoesNotSayHowMuchThePackageHolds() {
    assertThat(GroceryQuantityCalculator.packagesFor(700, null, null)).isEqualTo(1);
    assertThat(GroceryQuantityCalculator.packagesFor(700, new BigDecimal("1"), null)).isEqualTo(1);
  }

  /**
   * Litros y unidades no se convierten a gramos.
   *
   * <p>Un litro de aceite no pesa un kilo, y un huevo no pesa nada en particular: tratarlos como
   * masa sería un cálculo con aspecto de exacto y un error dentro.
   */
  @Test
  void doesNotTreatVolumeOrCountAsMass() {
    assertThat(GroceryQuantityCalculator.packagesFor(2000, new BigDecimal("1"), "L")).isEqualTo(1);
    assertThat(GroceryQuantityCalculator.packagesFor(2000, new BigDecimal("12"), "UD"))
        .isEqualTo(1);
  }

  /** Un alimento que la semana no pide es una unidad, no cero: nadie apunta «cero bolsas». */
  @Test
  void neverAsksForLessThanOne() {
    assertThat(GroceryQuantityCalculator.packagesFor(0, new BigDecimal("500"), "G")).isEqualTo(1);
  }

  /** Para líquidos en la compra semanal, estima botellas de 1 L (~1000 g/L) redondeando arriba. */
  @Test
  void packagesForCoveringEstimatesLitersForWeeklyShopping() {
    assertThat(GroceryQuantityCalculator.packagesForCovering(1500, new BigDecimal("1"), "L"))
        .hasValue(2);
    assertThat(GroceryQuantityCalculator.packagesForCovering(500, new BigDecimal("1"), "L"))
        .hasValue(1);
  }

  /** Criterio de aceptación #306: 14 raciones × 120 g = 1680 g, 60 g/huevo → 28 huevos → 3 × 12. */
  @Test
  void packagesForCoveringConvertsUnitsUsingFoodUnitWeightAndRoundsUp() {
    BigDecimal eggWeight = new BigDecimal("60.0");

    assertThat(
            GroceryQuantityCalculator.packagesForCovering(
                14 * 120, new BigDecimal("12"), "UD", eggWeight))
        .hasValue(3);
    assertThat(
            GroceryQuantityCalculator.packagesForCovering(
                4 * 120, new BigDecimal("12"), "UD", eggWeight))
        .hasValue(1);
    assertThat(
            GroceryQuantityCalculator.packagesForCovering(
                720, new BigDecimal("12"), "UD", eggWeight))
        .hasValue(1);
    assertThat(
            GroceryQuantityCalculator.packagesForCovering(
                721, new BigDecimal("12"), "UD", eggWeight))
        .hasValue(2);
    assertThat(
            GroceryQuantityCalculator.packagesForCovering(
                150, new BigDecimal("6"), "UD", eggWeight))
        .hasValue(1);
    assertThat(
            GroceryQuantityCalculator.packagesForCovering(
                370, new BigDecimal("6"), "UD", eggWeight))
        .hasValue(2);
  }

  /**
   * Criterio de aceptación #306: batata 500 g con pieza de 0,45 kg → 2 piezas (y 900 g exactos →
   * 2).
   */
  @Test
  void packagesForCoveringHandlesDecimalKilogramPiecesWithoutFloatingPointDrift() {
    assertThat(GroceryQuantityCalculator.packagesForCovering(500, new BigDecimal("0.45"), "KG"))
        .hasValue(2);
    assertThat(GroceryQuantityCalculator.packagesForCovering(900, new BigDecimal("0.45"), "KG"))
        .hasValue(2);
    assertThat(GroceryQuantityCalculator.packagesForCovering(510, new BigDecimal("0.17"), "KG"))
        .hasValue(3);
  }

  /**
   * Sin peso por unidad (en UD), sin cantidad declarada o con unidad no convertible devuelve vacío
   * en lugar de fingir un 1 como si hubiera salido de un cálculo real.
   */
  @Test
  void packagesForCoveringReturnsEmptyWhenQuantityCannotBeCalculated() {
    assertThat(GroceryQuantityCalculator.packagesForCovering(1680, new BigDecimal("12"), "UD"))
        .isEmpty();
    assertThat(
            GroceryQuantityCalculator.packagesForCovering(
                1680, new BigDecimal("12"), "UD", BigDecimal.ZERO))
        .isEmpty();
    assertThat(
            GroceryQuantityCalculator.packagesForCovering(
                1680, new BigDecimal("12"), "UD", new BigDecimal("-60")))
        .isEmpty();
    assertThat(GroceryQuantityCalculator.packagesForCovering(500, null, null)).isEmpty();
    assertThat(GroceryQuantityCalculator.packagesForCovering(500, new BigDecimal("0.45"), null))
        .isEmpty();
    assertThat(GroceryQuantityCalculator.packagesForCovering(500, BigDecimal.ZERO, "KG")).isEmpty();
    assertThat(GroceryQuantityCalculator.packagesForCovering(500, new BigDecimal("1"), "PACK"))
        .isEmpty();
    assertThat(GroceryQuantityCalculator.packagesForCovering(0, new BigDecimal("500"), "G"))
        .isEmpty();
  }

  /**
   * Un envase es calculable si declara cantidad positiva en G, KG o L, o en UD cuando el alimento
   * tiene peso por unidad positivo.
   */
  @Test
  void isCoverablePackageRecognizesConvertibleUnitsWithPositiveAmount() {
    assertThat(GroceryQuantityCalculator.isCoverablePackage(new BigDecimal("0.170"), "KG"))
        .isTrue();
    assertThat(GroceryQuantityCalculator.isCoverablePackage(new BigDecimal("200"), "g")).isTrue();
    assertThat(GroceryQuantityCalculator.isCoverablePackage(new BigDecimal("1"), "L")).isTrue();
    assertThat(
            GroceryQuantityCalculator.isCoverablePackage(
                new BigDecimal("12"), "UD", new BigDecimal("60")))
        .isTrue();

    assertThat(GroceryQuantityCalculator.isCoverablePackage(null, null)).isFalse();
    assertThat(GroceryQuantityCalculator.isCoverablePackage(new BigDecimal("500"), null)).isFalse();
    assertThat(GroceryQuantityCalculator.isCoverablePackage(new BigDecimal("0"), "G")).isFalse();
    assertThat(GroceryQuantityCalculator.isCoverablePackage(new BigDecimal("-1"), "KG")).isFalse();
    assertThat(GroceryQuantityCalculator.isCoverablePackage(new BigDecimal("12"), "UD")).isFalse();
    assertThat(
            GroceryQuantityCalculator.isCoverablePackage(
                new BigDecimal("12"), "UD", BigDecimal.ZERO))
        .isFalse();
  }

  @Test
  void packageGramsConvertsMassVolumeAndWeightedUnits() {
    assertThat(GroceryQuantityCalculator.packageGrams(new BigDecimal("500"), "G", null))
        .get()
        .isEqualTo(new BigDecimal("500"));
    assertThat(GroceryQuantityCalculator.packageGrams(new BigDecimal("0.8"), "KG", null))
        .get()
        .usingComparator(BigDecimal::compareTo)
        .isEqualTo(new BigDecimal("800"));
    assertThat(GroceryQuantityCalculator.packageGrams(new BigDecimal("1"), "L", null))
        .get()
        .usingComparator(BigDecimal::compareTo)
        .isEqualTo(new BigDecimal("1000"));
    assertThat(
            GroceryQuantityCalculator.packageGrams(
                new BigDecimal("12"), "UD", new BigDecimal("60")))
        .get()
        .usingComparator(BigDecimal::compareTo)
        .isEqualTo(new BigDecimal("720"));

    assertThat(GroceryQuantityCalculator.packageGrams(new BigDecimal("12"), "UD", null)).isEmpty();
    assertThat(GroceryQuantityCalculator.packageGrams(null, "KG", null)).isEmpty();
    assertThat(GroceryQuantityCalculator.packageGrams(new BigDecimal("1"), "PACK", null)).isEmpty();
  }
}
