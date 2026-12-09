package dev.diegobarrioh.forma.domain;

import java.time.LocalDate;
import java.util.Objects;
import java.util.Optional;

/**
 * Duración de un alimento en despensa (issue #307).
 *
 * <p>Modela explícitamente los tres estados sin recurrir a valores mágicos (FOR-134):
 *
 * <ul>
 *   <li><strong>Sin definir</strong> ({@link #unknown()}): no se sabe cuánto dura; por seguridad
 *       <em>no</em> se arrastra automáticamente de una semana a la siguiente.
 *   <li><strong>No caduca</strong> ({@link #indefinite()}): secos, aceite, suplementos en polvo,
 *       conservas o congelados; lo sobrante se arrastra sin fecha de caducidad.
 *   <li><strong>Perecedero</strong> ({@link #ofDays(int)}): caduca pasados {@code days} días desde
 *       la fecha de entrada; una vez superado ese plazo deja de descontarse.
 * </ul>
 */
public record FoodShelfLife(boolean nonPerishable, Integer days) {

  public FoodShelfLife {
    if (days != null && days <= 0) {
      throw new IllegalArgumentException("shelfLifeDays must be > 0 when present, was: " + days);
    }
    if (nonPerishable && days != null) {
      throw new IllegalArgumentException(
          "A non-perishable food cannot also declare shelfLifeDays: " + days);
    }
  }

  public static FoodShelfLife unknown() {
    return new FoodShelfLife(false, null);
  }

  public static FoodShelfLife indefinite() {
    return new FoodShelfLife(true, null);
  }

  public static FoodShelfLife ofDays(int days) {
    return new FoodShelfLife(false, days);
  }

  public static FoodShelfLife from(boolean nonPerishable, Integer days) {
    return new FoodShelfLife(nonPerishable, days);
  }

  /** Indica si lo sobrante de este alimento puede arrastrarse automáticamente a otra semana. */
  public boolean carriesOver() {
    return nonPerishable || days != null;
  }

  /** Indica que no consta duración ni si es no perecedero. */
  public boolean isUnknown() {
    return !carriesOver();
  }

  /**
   * Fecha de caducidad calculada a partir de {@code addedOn}, o vacío si el alimento no caduca o no
   * tiene duración definida.
   */
  public Optional<LocalDate> expiresOn(LocalDate addedOn) {
    Objects.requireNonNull(addedOn, "addedOn must not be null");
    return days == null ? Optional.empty() : Optional.of(addedOn.plusDays(days));
  }
}
