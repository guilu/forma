package dev.diegobarrioh.forma.domain;

import java.math.BigDecimal;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.function.Function;

/**
 * Regla de dominio para elegir el producto de tienda que mejor cubre un alimento del plan semanal
 * (issue #319).
 *
 * <p>Pura y sin dependencias de infraestructura (ADR-001). Apoya sus conversiones de envase en
 * {@link GroceryQuantityCalculator} para que el criterio de selección y el cálculo de envases
 * compartan exactamente la misma semántica ({@code G}, {@code KG}, {@code L} y {@code UD} con
 * {@code unitWeightGrams}).
 *
 * <p>Orden de preferencia cuando hay varios candidatos disponibles para el mismo alimento:
 *
 * <ol>
 *   <li><strong>Envase calculable</strong>: se prefiere un producto con el que {@link
 *       GroceryQuantityCalculator#packagesForCovering} puede calcular envases reales.
 *   <li><strong>Con precio</strong>: un producto con precio positivo gana a uno sin precio (o con
 *       precio no positivo).
 *   <li><strong>Menor coste total de compra</strong> para cubrir {@code neededGrams} ({@code
 *       envases × precio}), que es lo que de verdad se paga en esta lista. Si ninguno es
 *       calculable, se compara el precio del envase provisional (1 unidad).
 *   <li><strong>Menor precio por unidad comparable</strong> ({@code €/g}, equivalente a {@code
 *       €/kg}, {@code €/L} o {@code €/unidad} con {@code unitWeightGrams}) como desempate cuando el
 *       coste total coincide, usando multiplicación cruzada exacta en {@link BigDecimal}.
 *   <li><strong>Con origen en tienda</strong> ({@code external_id}): con todo lo anterior empatado,
 *       gana el producto importado de la tienda sobre uno tecleado a mano. El importado es el que
 *       se refresca (#318); el tecleado nunca, así que es el que tiene el precio en riesgo de estar
 *       viejo. Es la red de seguridad de #338 si vuelve a colarse un duplicado.
 *   <li><strong>Menor {@code id}</strong> como último desempate estable entre regeneraciones.
 * </ol>
 */
public final class StoreProductSelector {

  private static final Comparator<String> ID_ORDER =
      Comparator.nullsLast(Comparator.naturalOrder());

  private StoreProductSelector() {}

  /**
   * Candidato del catálogo de tienda para cubrir un alimento en la lista semanal.
   *
   * @param id identificador estable del producto (último desempate)
   * @param packageAmount cantidad declarada en el envase, o {@code null}
   * @param packageUnit unidad del envase ({@code G}, {@code KG}, {@code L}, {@code UD}...), o
   *     {@code null}
   * @param priceEur precio efectivo del envase en euros (del catálogo o sobrescrito por el usuario
   *     en {@code shopping_products}), o {@code null} si no tiene precio
   * @param fromStore {@code true} si el producto tiene origen en la tienda ({@code external_id}),
   *     {@code false} si se tecleó a mano
   */
  public record Candidate(
      String id,
      BigDecimal packageAmount,
      String packageUnit,
      BigDecimal priceEur,
      boolean fromStore) {}

  /**
   * Elige el mejor candidato para cubrir {@code neededGrams} de un alimento con peso por unidad
   * opcional {@code unitWeightGrams}.
   *
   * @return el candidato ganador, o vacío si {@code candidates} es nulo o está vacío
   */
  public static Optional<Candidate> selectBest(
      List<Candidate> candidates, BigDecimal neededGrams, BigDecimal unitWeightGrams) {
    return selectBest(candidates, Function.identity(), neededGrams, unitWeightGrams);
  }

  /**
   * Elige el mejor elemento de {@code items} proyectando cada uno a un {@link Candidate} mediante
   * {@code toCandidate}, sin acoplar el dominio al tipo del llamador.
   *
   * @return el elemento ganador, o vacío si {@code items} es nulo o está vacío
   */
  public static <T> Optional<T> selectBest(
      List<T> items,
      Function<T, Candidate> toCandidate,
      BigDecimal neededGrams,
      BigDecimal unitWeightGrams) {
    if (items == null || items.isEmpty()) {
      return Optional.empty();
    }
    Objects.requireNonNull(toCandidate, "toCandidate must not be null");
    Comparator<Candidate> order = comparator(neededGrams, unitWeightGrams);
    return items.stream().filter(Objects::nonNull).min(Comparator.comparing(toCandidate, order));
  }

  /**
   * Comparador estricto que ordena candidatos de más preferido a menos preferido para cubrir {@code
   * neededGrams} con peso por unidad opcional {@code unitWeightGrams}.
   */
  public static Comparator<Candidate> comparator(
      BigDecimal neededGrams, BigDecimal unitWeightGrams) {
    return (left, right) -> compare(left, right, neededGrams, unitWeightGrams);
  }

  private record Evaluation(
      boolean coverable,
      boolean priced,
      BigDecimal totalCostEur,
      BigDecimal priceEur,
      BigDecimal packageGrams,
      boolean fromStore,
      String id) {}

  private static Evaluation evaluate(
      Candidate candidate, BigDecimal neededGrams, BigDecimal unitWeightGrams) {
    Optional<BigDecimal> packageGrams =
        GroceryQuantityCalculator.packageGrams(
            candidate.packageAmount(), candidate.packageUnit(), unitWeightGrams);
    boolean coverable = packageGrams.isPresent();
    boolean priced = candidate.priceEur() != null && candidate.priceEur().signum() > 0;
    BigDecimal totalCost = null;
    if (priced) {
      if (coverable) {
        if (neededGrams != null && neededGrams.signum() > 0) {
          OptionalInt packages =
              GroceryQuantityCalculator.packagesForCovering(
                  neededGrams.doubleValue(),
                  candidate.packageAmount(),
                  candidate.packageUnit(),
                  unitWeightGrams);
          if (packages.isPresent()) {
            totalCost = candidate.priceEur().multiply(BigDecimal.valueOf(packages.getAsInt()));
          }
        }
      } else {
        // Sin envase calculable entra 1 envase provisional: el precio del envase es su coste.
        totalCost = candidate.priceEur();
      }
    }
    return new Evaluation(
        coverable,
        priced,
        totalCost,
        priced ? candidate.priceEur() : null,
        packageGrams.orElse(null),
        candidate.fromStore(),
        candidate.id());
  }

  private static int compare(
      Candidate left, Candidate right, BigDecimal neededGrams, BigDecimal unitWeightGrams) {
    if (left == right) {
      return 0;
    }
    if (left == null) {
      return 1;
    }
    if (right == null) {
      return -1;
    }
    Evaluation a = evaluate(left, neededGrams, unitWeightGrams);
    Evaluation b = evaluate(right, neededGrams, unitWeightGrams);

    int cmp = Boolean.compare(b.coverable(), a.coverable());
    if (cmp != 0) {
      return cmp;
    }
    cmp = Boolean.compare(b.priced(), a.priced());
    if (cmp != 0) {
      return cmp;
    }
    cmp = compareNullableDecimal(a.totalCostEur(), b.totalCostEur());
    if (cmp != 0) {
      return cmp;
    }
    cmp = comparePricePerGram(a, b);
    if (cmp != 0) {
      return cmp;
    }
    cmp = Boolean.compare(b.fromStore(), a.fromStore());
    if (cmp != 0) {
      return cmp;
    }
    return ID_ORDER.compare(a.id(), b.id());
  }

  private static int compareNullableDecimal(BigDecimal a, BigDecimal b) {
    if (a == null && b == null) {
      return 0;
    }
    if (a == null) {
      return 1;
    }
    if (b == null) {
      return -1;
    }
    return a.compareTo(b);
  }

  private static int comparePricePerGram(Evaluation a, Evaluation b) {
    boolean aComparable = a.priceEur() != null && a.packageGrams() != null;
    boolean bComparable = b.priceEur() != null && b.packageGrams() != null;
    if (!aComparable && !bComparable) {
      return 0;
    }
    if (!aComparable) {
      return 1;
    }
    if (!bComparable) {
      return -1;
    }
    // a.price / a.grams < b.price / b.grams  <=>  a.price * b.grams < b.price * a.grams
    return a.priceEur()
        .multiply(b.packageGrams())
        .compareTo(b.priceEur().multiply(a.packageGrams()));
  }
}
