package dev.diegobarrioh.forma.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.OptionalInt;

/**
 * Existencia en despensa de un alimento para un usuario (issue #307), expresada en gramos.
 *
 * <p>Inmutable y libre de frameworks (ADR-001). {@code expiresOn == null} significa que no tiene
 * fecha de caducidad (alimento no perecedero o existencia manual de un alimento sin caducidad
 * configurada). Se considera caducada estrictamente después de {@code expiresOn} ({@code
 * referenceDate.isAfter(expiresOn)}).
 */
public record PantryItem(
    String foodId,
    BigDecimal grams,
    LocalDate addedOn,
    LocalDate expiresOn,
    PantryItemSource source,
    PantryConsumptionSource consumptionSource) {

  /** Ventana por defecto en días para avisar de existencias próximas a caducar (issue #326). */
  public static final int DEFAULT_EXPIRING_SOON_DAYS = 3;

  public PantryItem {
    if (foodId == null || foodId.isBlank()) {
      throw new IllegalArgumentException("foodId must not be blank");
    }
    foodId = foodId.trim();
    Objects.requireNonNull(grams, "grams must not be null");
    grams = grams.setScale(1, RoundingMode.HALF_UP);
    if (grams.signum() <= 0) {
      throw new IllegalArgumentException("grams must be > 0, was: " + grams);
    }
    Objects.requireNonNull(addedOn, "addedOn must not be null");
    if (expiresOn != null && expiresOn.isBefore(addedOn)) {
      throw new IllegalArgumentException(
          "expiresOn (" + expiresOn + ") must not be before addedOn (" + addedOn + ")");
    }
    Objects.requireNonNull(source, "source must not be null");
    if (source == PantryItemSource.MANUAL && consumptionSource != null) {
      throw new IllegalArgumentException("consumptionSource must be null for MANUAL pantry items");
    }
  }

  public PantryItem(
      String foodId,
      BigDecimal grams,
      LocalDate addedOn,
      LocalDate expiresOn,
      PantryItemSource source) {
    this(foodId, grams, addedOn, expiresOn, source, null);
  }

  /** Indica si la existencia está caducada en {@code referenceDate}. */
  public boolean isExpiredOn(LocalDate referenceDate) {
    Objects.requireNonNull(referenceDate, "referenceDate must not be null");
    return expiresOn != null && expiresOn.isBefore(referenceDate);
  }

  /**
   * Días completos hasta {@code expiresOn} respecto a {@code referenceDate} ({@code 0} si caduca
   * hoy, negativo si ya caducó), o vacío si la existencia no tiene caducidad.
   */
  public OptionalInt daysUntilExpiryOn(LocalDate referenceDate) {
    Objects.requireNonNull(referenceDate, "referenceDate must not be null");
    if (expiresOn == null) {
      return OptionalInt.empty();
    }
    return OptionalInt.of(Math.toIntExact(ChronoUnit.DAYS.between(referenceDate, expiresOn)));
  }

  /**
   * Indica si la existencia tiene caducidad, todavía no está caducada en {@code referenceDate} y
   * vence dentro de los próximos {@code withinDays} días (inclusive: {@code 0 <= días <=
   * withinDays}). Una existencia sin caducidad nunca devuelve {@code true}.
   */
  public boolean isExpiringSoonOn(LocalDate referenceDate, int withinDays) {
    Objects.requireNonNull(referenceDate, "referenceDate must not be null");
    if (withinDays < 0) {
      throw new IllegalArgumentException("withinDays must be >= 0, was: " + withinDays);
    }
    if (expiresOn == null) {
      return false;
    }
    return !expiresOn.isBefore(referenceDate)
        && !expiresOn.isAfter(referenceDate.plusDays(withinDays));
  }

  /** Gramos utilizables en {@code referenceDate}: cero si está caducada, {@code grams} si no. */
  public BigDecimal availableGramsOn(LocalDate referenceDate) {
    return isExpiredOn(referenceDate) ? BigDecimal.ZERO : grams;
  }
}
