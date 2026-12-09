package dev.diegobarrioh.forma.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.Objects;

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
    PantryItemSource source) {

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
  }

  /** Indica si la existencia está caducada en {@code referenceDate}. */
  public boolean isExpiredOn(LocalDate referenceDate) {
    Objects.requireNonNull(referenceDate, "referenceDate must not be null");
    return expiresOn != null && expiresOn.isBefore(referenceDate);
  }

  /** Gramos utilizables en {@code referenceDate}: cero si está caducada, {@code grams} si no. */
  public BigDecimal availableGramsOn(LocalDate referenceDate) {
    return isExpiredOn(referenceDate) ? BigDecimal.ZERO : grams;
  }
}
