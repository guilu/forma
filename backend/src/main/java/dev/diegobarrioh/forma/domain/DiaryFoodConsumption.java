package dev.diegobarrioh.forma.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Consumo real de alimentos registrado en el diario durante un periodo cerrado (issue #325).
 *
 * <p>Sin dependencias de infraestructura (ADR-001). Distingue explícitamente entre un día <em>sin
 * registros</em> (ausente de {@link #loggedDates()}, que cae al plan) y un día <em>con
 * registros</em> (presente en {@link #loggedDates()}) en el que un alimento concreto puede tener
 * {@code 0 g} consumidos porque el usuario se saltó esa comida o comió otra cosa.
 */
public final class DiaryFoodConsumption {

  public static final DiaryFoodConsumption EMPTY = new DiaryFoodConsumption(Set.of(), Map.of());

  private final Set<LocalDate> loggedDates;
  private final Map<LocalDate, Map<String, BigDecimal>> gramsByDateAndFood;

  public DiaryFoodConsumption(
      Set<LocalDate> loggedDates, Map<LocalDate, Map<String, BigDecimal>> gramsByDateAndFood) {
    Objects.requireNonNull(loggedDates, "loggedDates must not be null");
    Objects.requireNonNull(gramsByDateAndFood, "gramsByDateAndFood must not be null");

    Set<LocalDate> dates = new HashSet<>(loggedDates);
    if (dates.contains(null)) {
      throw new IllegalArgumentException("loggedDates must not contain null");
    }

    Map<LocalDate, Map<String, BigDecimal>> copied = new HashMap<>();
    for (Map.Entry<LocalDate, Map<String, BigDecimal>> dayEntry : gramsByDateAndFood.entrySet()) {
      LocalDate date = Objects.requireNonNull(dayEntry.getKey(), "date key must not be null");
      Map<String, BigDecimal> foods = dayEntry.getValue();
      dates.add(date);
      if (foods == null || foods.isEmpty()) {
        continue;
      }
      Map<String, BigDecimal> normalizedFoods = new HashMap<>();
      for (Map.Entry<String, BigDecimal> foodEntry : foods.entrySet()) {
        String foodId = foodEntry.getKey();
        BigDecimal grams = foodEntry.getValue();
        if (foodId == null || foodId.isBlank()) {
          throw new IllegalArgumentException("foodId must not be blank");
        }
        if (grams == null) {
          continue;
        }
        if (grams.signum() < 0) {
          throw new IllegalArgumentException("grams must be >= 0, was: " + grams);
        }
        BigDecimal scaled = grams.setScale(1, RoundingMode.HALF_UP);
        if (scaled.signum() > 0) {
          normalizedFoods.merge(foodId.trim(), scaled, BigDecimal::add);
        }
      }
      if (!normalizedFoods.isEmpty()) {
        copied.put(date, Collections.unmodifiableMap(normalizedFoods));
      }
    }

    this.loggedDates = Collections.unmodifiableSet(dates);
    this.gramsByDateAndFood = Collections.unmodifiableMap(copied);
  }

  public static Builder builder() {
    return new Builder();
  }

  /** Verdadero cuando no hay ningún día con registros de comida en el periodo. */
  public boolean isEmpty() {
    return loggedDates.isEmpty();
  }

  /** Fechas que tienen al menos un registro de comida en el diario (el agua no cuenta). */
  public Set<LocalDate> loggedDates() {
    return loggedDates;
  }

  /** Indica si {@code date} tiene al menos un registro de comida en el diario. */
  public boolean hasLogsOn(LocalDate date) {
    Objects.requireNonNull(date, "date must not be null");
    return loggedDates.contains(date);
  }

  /** Gramos de {@code foodId} registrados en el diario en {@code date}, o cero si no consta. */
  public BigDecimal gramsOn(LocalDate date, String foodId) {
    Objects.requireNonNull(date, "date must not be null");
    if (foodId == null || foodId.isBlank()) {
      return BigDecimal.ZERO;
    }
    Map<String, BigDecimal> foods = gramsByDateAndFood.get(date);
    if (foods == null) {
      return BigDecimal.ZERO;
    }
    return foods.getOrDefault(foodId, BigDecimal.ZERO);
  }

  /**
   * Indica si el diario registra algún consumo positivo de {@code foodId} en {@code [fromInclusive,
   * toExclusive)}.
   */
  public boolean hasConsumptionForFoodBetween(
      String foodId, LocalDate fromInclusive, LocalDate toExclusive) {
    Objects.requireNonNull(fromInclusive, "fromInclusive must not be null");
    Objects.requireNonNull(toExclusive, "toExclusive must not be null");
    if (foodId == null || foodId.isBlank() || gramsByDateAndFood.isEmpty()) {
      return false;
    }
    for (Map.Entry<LocalDate, Map<String, BigDecimal>> entry : gramsByDateAndFood.entrySet()) {
      LocalDate date = entry.getKey();
      if (!date.isBefore(fromInclusive)
          && date.isBefore(toExclusive)
          && entry.getValue().containsKey(foodId)) {
        return true;
      }
    }
    return false;
  }

  @Override
  public boolean equals(Object other) {
    if (this == other) {
      return true;
    }
    if (!(other instanceof DiaryFoodConsumption that)) {
      return false;
    }
    return loggedDates.equals(that.loggedDates)
        && gramsByDateAndFood.equals(that.gramsByDateAndFood);
  }

  @Override
  public int hashCode() {
    return Objects.hash(loggedDates, gramsByDateAndFood);
  }

  /** Constructor incremental para acumular fechas registradas y gramos consumidos por alimento. */
  public static final class Builder {
    private final Set<LocalDate> loggedDates = new HashSet<>();
    private final Map<LocalDate, Map<String, BigDecimal>> gramsByDateAndFood = new HashMap<>();

    public Builder recordLoggedDate(LocalDate date) {
      loggedDates.add(Objects.requireNonNull(date, "date must not be null"));
      return this;
    }

    public Builder addConsumption(LocalDate date, String foodId, BigDecimal grams) {
      Objects.requireNonNull(date, "date must not be null");
      loggedDates.add(date);
      if (foodId == null || foodId.isBlank() || grams == null || grams.signum() <= 0) {
        return this;
      }
      BigDecimal scaled = grams.setScale(1, RoundingMode.HALF_UP);
      if (scaled.signum() > 0) {
        gramsByDateAndFood
            .computeIfAbsent(date, key -> new HashMap<>())
            .merge(foodId.trim(), scaled, BigDecimal::add);
      }
      return this;
    }

    public DiaryFoodConsumption build() {
      if (loggedDates.isEmpty()) {
        return EMPTY;
      }
      return new DiaryFoodConsumption(loggedDates, gramsByDateAndFood);
    }
  }
}
