package dev.diegobarrioh.forma.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * Cuántos envases hay que comprar para cubrir los gramos que pide el plan.
 *
 * <p>Puro y sin dependencias (ADR-001): entra lo que la semana necesita y lo que la tienda vende,
 * sale un número de envases. Aquí no se lee ni se escribe nada.
 *
 * <p><b>Se redondea siempre hacia arriba.</b> 560 g de avena en bolsas de 500 g son dos bolsas, no
 * una y pico: en la compra no existe la fracción de envase, y quedarse corto es peor que sobrar —
 * uno se arregla la semana que viene y el otro te deja sin desayunar el domingo.
 *
 * <p><b>Sin dato suficiente no se finge un resultado.</b> {@link #packagesForCovering} devuelve
 * {@link OptionalInt#empty()} cuando falta la cantidad del envase, la unidad no es convertible o el
 * envase va en {@code UD} pero el alimento no declara {@code unitWeightGrams}. Quien llama decide
 * entonces cómo marcar el artículo («cantidad sin calcular») en vez de presentar un 1 como si
 * hubiera salido de una cuenta real.
 */
public final class GroceryQuantityCalculator {

  private static final BigDecimal THOUSAND = BigDecimal.valueOf(1000);

  private GroceryQuantityCalculator() {}

  /**
   * Envases necesarios para cubrir {@code neededGrams} convirtiendo solo unidades de masa ({@code
   * G} y {@code KG}). Devuelve 1 cuando no aplica.
   *
   * @param neededGrams lo que suma la semana del plan para ese alimento
   * @param packageAmount lo que trae el envase, o {@code null} si la tienda no lo dice
   * @param packageUnit la unidad de esa cantidad ("g", "kg", "l", "ud"), tal y como la declara la
   *     tienda
   * @return al menos 1, siempre
   */
  public static int packagesFor(double neededGrams, BigDecimal packageAmount, String packageUnit) {
    if (neededGrams <= 0 || packageAmount == null || packageAmount.signum() <= 0) {
      return 1;
    }
    BigDecimal packageGrams = massGramsPerPackage(packageAmount, packageUnit);
    if (packageGrams == null || packageGrams.signum() <= 0) {
      return 1;
    }
    return ceilDivideAtLeastOne(BigDecimal.valueOf(neededGrams), packageGrams);
  }

  /**
   * Envases necesarios para cubrir {@code neededGrams} en la compra semanal sin peso por unidad del
   * alimento.
   */
  public static OptionalInt packagesForCovering(
      double neededGrams, BigDecimal packageAmount, String packageUnit) {
    return packagesForCovering(neededGrams, packageAmount, packageUnit, null);
  }

  /**
   * Envases necesarios para cubrir {@code neededGrams} en la compra semanal:
   *
   * <ul>
   *   <li>{@code G} y {@code KG}: conversión directa a gramos.
   *   <li>{@code L}: estimación de ~1000 g/L para líquidos.
   *   <li>{@code UD}: convierte gramos → unidades redondeando hacia arriba con {@code
   *       unitWeightGrams}, y unidades → envases redondeando hacia arriba con {@code
   *       packageAmount}. Si falta {@code unitWeightGrams} (o es {@code <= 0}), devuelve vacío.
   *   <li>Cualquier otra unidad o ausencia de cantidad positiva: devuelve vacío.
   * </ul>
   *
   * @return número entero de envases (&gt;= 1), o vacío si no se puede calcular con los datos
   *     disponibles
   */
  public static OptionalInt packagesForCovering(
      double neededGrams,
      BigDecimal packageAmount,
      String packageUnit,
      BigDecimal unitWeightGrams) {
    if (neededGrams <= 0
        || packageAmount == null
        || packageAmount.signum() <= 0
        || packageUnit == null
        || packageUnit.isBlank()) {
      return OptionalInt.empty();
    }
    BigDecimal needed = BigDecimal.valueOf(neededGrams);
    return switch (packageUnit.trim().toUpperCase(Locale.ROOT)) {
      case "G" -> OptionalInt.of(ceilDivideAtLeastOne(needed, packageAmount));
      case "KG", "L" ->
          OptionalInt.of(ceilDivideAtLeastOne(needed, packageAmount.multiply(THOUSAND)));
      case "UD" -> {
        if (unitWeightGrams == null || unitWeightGrams.signum() <= 0) {
          yield OptionalInt.empty();
        }
        BigDecimal neededUnits = needed.divide(unitWeightGrams, 0, RoundingMode.CEILING);
        yield OptionalInt.of(ceilDivideAtLeastOne(neededUnits, packageAmount));
      }
      default -> OptionalInt.empty();
    };
  }

  /**
   * Indica si el envase permite calcular envases semanales sin peso por unidad ({@code G}, {@code
   * KG} o {@code L} con cantidad positiva).
   */
  public static boolean isCoverablePackage(BigDecimal packageAmount, String packageUnit) {
    return isCoverablePackage(packageAmount, packageUnit, null);
  }

  /**
   * Indica si el envase declara una cantidad positiva y una unidad que {@link #packagesForCovering}
   * puede calcular ({@code G}, {@code KG}, {@code L}, o {@code UD} cuando el alimento tiene {@code
   * unitWeightGrams} positivo).
   */
  public static boolean isCoverablePackage(
      BigDecimal packageAmount, String packageUnit, BigDecimal unitWeightGrams) {
    return packagesForCovering(1.0, packageAmount, packageUnit, unitWeightGrams).isPresent();
  }

  /**
   * Gramos que contiene un envase del producto, o vacío si no declara cantidad positiva, la unidad
   * no es convertible o va en {@code UD} sin {@code unitWeightGrams} positivo en el alimento (issue
   * #307).
   *
   * <ul>
   *   <li>{@code G}: {@code packageAmount}
   *   <li>{@code KG}, {@code L}: {@code packageAmount × 1000} (estimación ~1000 g/L para líquidos)
   *   <li>{@code UD}: {@code packageAmount × unitWeightGrams}
   * </ul>
   */
  public static Optional<BigDecimal> packageGrams(
      BigDecimal packageAmount, String packageUnit, BigDecimal unitWeightGrams) {
    if (packageAmount == null
        || packageAmount.signum() <= 0
        || packageUnit == null
        || packageUnit.isBlank()) {
      return Optional.empty();
    }
    return switch (packageUnit.trim().toUpperCase(Locale.ROOT)) {
      case "G" -> Optional.of(packageAmount);
      case "KG", "L" -> Optional.of(packageAmount.multiply(THOUSAND));
      case "UD" -> {
        if (unitWeightGrams == null || unitWeightGrams.signum() <= 0) {
          yield Optional.empty();
        }
        yield Optional.of(packageAmount.multiply(unitWeightGrams));
      }
      default -> Optional.empty();
    };
  }

  private static BigDecimal massGramsPerPackage(BigDecimal amount, String unit) {
    if (unit == null || unit.isBlank()) {
      return null;
    }
    return switch (unit.trim().toUpperCase(Locale.ROOT)) {
      case "G" -> amount;
      case "KG" -> amount.multiply(THOUSAND);
      default -> null;
    };
  }

  private static int ceilDivideAtLeastOne(BigDecimal numerator, BigDecimal denominator) {
    int divided = numerator.divide(denominator, 0, RoundingMode.CEILING).intValueExact();
    return Math.max(1, divided);
  }
}
