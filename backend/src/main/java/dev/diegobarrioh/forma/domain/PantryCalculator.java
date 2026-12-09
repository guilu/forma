package dev.diegobarrioh.forma.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Reglas puras de despensa (issue #307): descuento al generar la lista de la compra y cálculo del
 * sobrante al cerrar una semana anterior.
 *
 * <p>Sin dependencias de infraestructura (ADR-001).
 *
 * <p><strong>Modelo de cierre semanal e idempotencia:</strong>
 *
 * <ul>
 *   <li>Generar la lista de la semana {@code W} solo <em>lee</em> la despensa no caducada en {@code
 *       W} y calcula cuánto descontar; nunca modifica la despensa por sí mismo, así que regenerar
 *       varias veces en la misma semana produce exactamente el mismo resultado.
 *   <li>Al pasar a una semana nueva {@code W'} posterior a la de la lista anterior {@code W}, la
 *       semana {@code W} se cierra una sola vez: {@code comprado (solo artículos marcados checked y
 *       con envase convertible y cantidad calculada) + despensa disponible en W − gramos pedidos en
 *       W}. Si sobra algo positivo, el alimento declara duración (o no caduca) y no está ya
 *       caducado al empezar {@code W'}, pasa a la despensa como {@link PantryItemSource#AUTO}.
 *   <li>Cuando no hubo compra nueva en {@code W} (el alimento se cubrió con existencias previas),
 *       el sobrante conserva {@code addedOn} y {@code expiresOn} originales para que un alimento
 *       perecedero nunca alargue su vida útil indefinidamente.
 * </ul>
 */
public final class PantryCalculator {

  private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(1, RoundingMode.HALF_UP);

  private PantryCalculator() {}

  /** Resultado de descontar la despensa disponible de los gramos pedidos por el plan. */
  public record Deduction(BigDecimal deductedGrams, BigDecimal remainingToBuyGrams) {
    public boolean isFullyCovered() {
      return remainingToBuyGrams.signum() == 0;
    }
  }

  /** Datos de un alimento en la semana que se cierra para calcular su sobrante automático. */
  public record WeekItemClosure(
      String foodId,
      BigDecimal requiredGrams,
      int quantity,
      boolean checked,
      boolean quantityCalculated,
      Optional<BigDecimal> packageGrams,
      PantryItem existingPantry,
      FoodShelfLife shelfLife,
      LocalDate closedWeekStartDate,
      LocalDate nextWeekStartDate) {

    public WeekItemClosure {
      if (foodId == null || foodId.isBlank()) {
        throw new IllegalArgumentException("foodId must not be blank");
      }
      Objects.requireNonNull(requiredGrams, "requiredGrams must not be null");
      if (requiredGrams.signum() <= 0) {
        throw new IllegalArgumentException("requiredGrams must be > 0");
      }
      if (quantity < 0) {
        throw new IllegalArgumentException("quantity must be >= 0");
      }
      packageGrams = packageGrams == null ? Optional.empty() : packageGrams;
      shelfLife = shelfLife == null ? FoodShelfLife.unknown() : shelfLife;
      Objects.requireNonNull(closedWeekStartDate, "closedWeekStartDate must not be null");
      Objects.requireNonNull(nextWeekStartDate, "nextWeekStartDate must not be null");
    }
  }

  /**
   * Descuenta de {@code requiredGrams} los gramos no caducados disponibles en despensa a fecha
   * {@code weekStartDate}.
   */
  public static Deduction deduct(
      BigDecimal requiredGrams, PantryItem existing, LocalDate weekStartDate) {
    return deduct(requiredGrams, List.of(), existing, weekStartDate);
  }

  /**
   * Como {@link #deduct(BigDecimal, PantryItem, LocalDate)}, pero sin cubrir con la despensa los
   * usos que caen después de su caducidad: un yogur que caduca el miércoles no cubre el del jueves.
   * Cada uso se fecha como {@code weekStartDate} más su día de la semana. Sin usos (o sin fecha de
   * caducidad) la despensa puede cubrir la semana entera.
   */
  public static Deduction deduct(
      BigDecimal requiredGrams,
      List<ShoppingListItemUse> uses,
      PantryItem existing,
      LocalDate weekStartDate) {
    Objects.requireNonNull(requiredGrams, "requiredGrams must not be null");
    Objects.requireNonNull(weekStartDate, "weekStartDate must not be null");
    if (requiredGrams.signum() <= 0) {
      return new Deduction(ZERO, ZERO);
    }
    BigDecimal normalizedRequired = requiredGrams.setScale(1, RoundingMode.HALF_UP);
    BigDecimal available = existing == null ? ZERO : existing.availableGramsOn(weekStartDate);
    if (existing != null && existing.expiresOn() != null && uses != null && !uses.isEmpty()) {
      BigDecimal usableBeforeExpiry =
          uses.stream()
              .filter(
                  use ->
                      !weekStartDate
                          .plusDays(use.dayOfWeek().getValue() - 1L)
                          .isAfter(existing.expiresOn()))
              .map(ShoppingListItemUse::grams)
              .reduce(BigDecimal.ZERO, BigDecimal::add);
      available = available.min(usableBeforeExpiry);
    }
    if (available.signum() <= 0) {
      return new Deduction(ZERO, normalizedRequired);
    }
    BigDecimal deducted = normalizedRequired.min(available).setScale(1, RoundingMode.HALF_UP);
    BigDecimal remaining =
        normalizedRequired
            .subtract(deducted)
            .max(BigDecimal.ZERO)
            .setScale(1, RoundingMode.HALF_UP);
    return new Deduction(deducted, remaining);
  }

  /**
   * Calcula la existencia que queda en despensa tras cerrar la semana anterior para un alimento.
   * Devuelve vacío si no sobra nada, si el alimento no tiene caducidad configurada (política
   * conservadora) o si el sobrante ya está caducado en {@code nextWeekStartDate}.
   */
  public static Optional<PantryItem> carryoverOnWeekClose(WeekItemClosure input) {
    Objects.requireNonNull(input, "input must not be null");

    BigDecimal boughtGrams = BigDecimal.ZERO;
    if (input.checked()
        && input.quantity() > 0
        && input.quantityCalculated()
        && input.packageGrams().isPresent()
        && input.packageGrams().get().signum() > 0) {
      boughtGrams = input.packageGrams().get().multiply(BigDecimal.valueOf(input.quantity()));
    }

    BigDecimal availableBefore =
        input.existingPantry() == null
            ? BigDecimal.ZERO
            : input.existingPantry().availableGramsOn(input.closedWeekStartDate());

    BigDecimal remaining =
        boughtGrams
            .add(availableBefore)
            .subtract(input.requiredGrams())
            .setScale(1, RoundingMode.HALF_UP);

    if (remaining.signum() <= 0) {
      return Optional.empty();
    }

    if (!input.shelfLife().carriesOver()) {
      return Optional.empty();
    }

    LocalDate addedOn;
    LocalDate expiresOn;
    if (boughtGrams.signum() > 0) {
      addedOn = input.closedWeekStartDate();
      expiresOn = input.shelfLife().expiresOn(addedOn).orElse(null);
    } else {
      addedOn = input.existingPantry().addedOn();
      expiresOn = input.existingPantry().expiresOn();
      if (expiresOn == null) {
        expiresOn = input.shelfLife().expiresOn(addedOn).orElse(null);
      }
    }

    PantryItem candidate =
        new PantryItem(input.foodId(), remaining, addedOn, expiresOn, PantryItemSource.AUTO);
    if (candidate.isExpiredOn(input.nextWeekStartDate())) {
      return Optional.empty();
    }
    return Optional.of(candidate);
  }
}
