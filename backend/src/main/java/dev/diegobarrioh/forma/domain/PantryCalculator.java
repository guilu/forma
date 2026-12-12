package dev.diegobarrioh.forma.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Reglas puras de despensa (issues #307, #323 y #325): descuento al generar la lista de la compra y
 * cálculo del sobrante al cerrar una semana anterior.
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
 *       semana {@code W} se cierra una sola vez. Si se saltaron varias semanas sin regenerar, se
 *       descuenta el consumo de cada semana transcurrida entre {@code W} y {@code W'} (al menos
 *       una) para que la despensa quede corta antes que larga.
 *   <li><strong>Origen del consumo por día (#325):</strong> para cada día del periodo cerrado, si
 *       el diario tiene registros de comida ese día (el agua no cuenta), el consumo sale del diario
 *       (comidas del plan marcadas como hechas + registros fuera del plan con alimento y gramos; lo
 *       planificado sin marcar no consume); en los días sin ningún registro en el diario, el
 *       consumo sale del plan como antes. El sobrante automático registra si su descuento vino del
 *       diario ({@link PantryConsumptionSource#DIARY}), del plan ({@link
 *       PantryConsumptionSource#PLAN}) o de ambos ({@link PantryConsumptionSource#MIXED}).
 *   <li><strong>Sin corrección manual en el periodo cerrado</strong> (existencia ausente, {@link
 *       PantryItemSource#AUTO} o {@link PantryItemSource#MANUAL} fechada antes de {@code W}):
 *       {@code comprado (solo artículos marcados checked, con cantidad calculada y envase
 *       convertible) + despensa disponible en W − consumo de cada semana transcurrida}. Si sobra
 *       algo positivo, el alimento declara duración (o no caduca) y no está ya caducado al empezar
 *       {@code W'}, pasa a la despensa como {@link PantryItemSource#AUTO}.
 *   <li><strong>Corrección manual durante el periodo cerrado</strong> ({@link
 *       PantryItemSource#MANUAL} con fecha de recuento {@code countedOn} en {@code [W, W')},
 *       derivada de {@code pantry_item.updated_at} en la zona horaria del reloj de la aplicación):
 *       <ul>
 *         <li>Lo contado a mano se interpreta como el <em>total físico</em> que había en la
 *             despensa ese día. Por recomendación de #323 (y para no duplicar nunca un envase),
 *             cualquier compra marcada en la lista de {@code W} se supone ya incluida dentro de ese
 *             recuento y <strong>no</strong> se vuelve a sumar.
 *         <li>Solo se descuenta el consumo desde {@code countedOn} (inclusive) hasta {@code W'}
 *             (excluido), aplicando a cada día esa misma regla diario/plan. Los días anteriores a
 *             {@code countedOn} no se descuentan ni por diario ni por plan. Si no hay usos
 *             detallados ni registros en el diario, cae de forma conservadora al consumo semanal
 *             completo.
 *         <li>El sobrante resultante pasa a {@code W'} como {@link PantryItemSource#AUTO},
 *             conservando {@code addedOn} y {@code expiresOn} de la existencia manual si el
 *             alimento arrastra y no caduca antes de {@code W'}.
 *       </ul>
 *   <li><strong>Corrección manual ya en {@code W'} o posterior</strong> ({@code countedOn >= W'}):
 *       corresponde a un recuento hecho ya en la semana nueva (por ejemplo, antes de pulsar
 *       «Generar nueva lista» el lunes); cerrar {@code W} no descuenta nada de la semana pasada y
 *       conserva intacta la existencia manual.
 *   <li>Cuando no hubo compra nueva contabilizada en {@code W} (alimento cubierto con existencias
 *       previas o corregido manualmente en el periodo), el sobrante conserva {@code addedOn} y
 *       {@code expiresOn} originales para que un alimento perecedero nunca alargue su vida útil
 *       indefinidamente.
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

  /**
   * Datos de un alimento en la semana que se cierra para calcular su sobrante automático.
   *
   * @param foodId identificador del alimento en {@code food_catalog}
   * @param requiredGrams gramos semanales pedidos por el plan en una semana ({@code 0} si el
   *     alimento solo estaba en despensa y se consumió fuera del plan)
   * @param uses usos semanales fechados por día de la semana (#304); vacíos si no se conocen
   * @param quantity número de envases en la lista cerrada
   * @param checked si el artículo se marcó como comprado
   * @param quantityCalculated si la cantidad se calculó a partir del plan y del envase (#306)
   * @param packageGrams gramos por envase si es convertible
   * @param existingPantry existencia previa en despensa, o {@code null} si no hay
   * @param manualCountedOn fecha local en la que el usuario hizo la corrección manual (solo aplica
   *     cuando {@code existingPantry != null && existingPantry.source() == MANUAL}; en cualquier
   *     otro caso se normaliza a {@code null})
   * @param shelfLife política de duración/caducidad del alimento
   * @param closedWeekStartDate lunes de la semana cuya lista se cierra
   * @param nextWeekStartDate lunes de la nueva semana que comienza
   * @param diaryConsumption consumo real registrado en el diario para el periodo cerrado (#325)
   */
  public record WeekItemClosure(
      String foodId,
      BigDecimal requiredGrams,
      List<ShoppingListItemUse> uses,
      int quantity,
      boolean checked,
      boolean quantityCalculated,
      Optional<BigDecimal> packageGrams,
      PantryItem existingPantry,
      LocalDate manualCountedOn,
      FoodShelfLife shelfLife,
      LocalDate closedWeekStartDate,
      LocalDate nextWeekStartDate,
      DiaryFoodConsumption diaryConsumption) {

    public WeekItemClosure {
      if (foodId == null || foodId.isBlank()) {
        throw new IllegalArgumentException("foodId must not be blank");
      }
      Objects.requireNonNull(requiredGrams, "requiredGrams must not be null");
      if (requiredGrams.signum() < 0) {
        throw new IllegalArgumentException("requiredGrams must be >= 0");
      }
      uses = uses == null ? List.of() : List.copyOf(uses);
      if (quantity < 0) {
        throw new IllegalArgumentException("quantity must be >= 0");
      }
      packageGrams = packageGrams == null ? Optional.empty() : packageGrams;
      shelfLife = shelfLife == null ? FoodShelfLife.unknown() : shelfLife;
      Objects.requireNonNull(closedWeekStartDate, "closedWeekStartDate must not be null");
      Objects.requireNonNull(nextWeekStartDate, "nextWeekStartDate must not be null");
      if (existingPantry == null || existingPantry.source() != PantryItemSource.MANUAL) {
        manualCountedOn = null;
      }
      diaryConsumption = diaryConsumption == null ? DiaryFoodConsumption.EMPTY : diaryConsumption;
    }

    /** Constructor sin registros de diario (cae íntegramente al plan). */
    public WeekItemClosure(
        String foodId,
        BigDecimal requiredGrams,
        List<ShoppingListItemUse> uses,
        int quantity,
        boolean checked,
        boolean quantityCalculated,
        Optional<BigDecimal> packageGrams,
        PantryItem existingPantry,
        LocalDate manualCountedOn,
        FoodShelfLife shelfLife,
        LocalDate closedWeekStartDate,
        LocalDate nextWeekStartDate) {
      this(
          foodId,
          requiredGrams,
          uses,
          quantity,
          checked,
          quantityCalculated,
          packageGrams,
          existingPantry,
          manualCountedOn,
          shelfLife,
          closedWeekStartDate,
          nextWeekStartDate,
          DiaryFoodConsumption.EMPTY);
    }

    /** Constructor simplificado sin usos por día, fecha de corrección manual ni diario. */
    public WeekItemClosure(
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
      this(
          foodId,
          requiredGrams,
          List.of(),
          quantity,
          checked,
          quantityCalculated,
          packageGrams,
          existingPantry,
          null,
          shelfLife,
          closedWeekStartDate,
          nextWeekStartDate,
          DiaryFoodConsumption.EMPTY);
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
   *
   * <p>Si existe una corrección manual fechada en {@code nextWeekStartDate} o después, se devuelve
   * tal cual porque ya pertenece a la semana nueva. Si está fechada dentro de {@code
   * [closedWeekStartDate, nextWeekStartDate)}, se toma como el total físico contado ese día (sin
   * volver a sumar compras marcadas esa semana) y solo se resta el consumo desde {@code
   * manualCountedOn} (inclusive) hasta {@code nextWeekStartDate} (excluido).
   */
  public static Optional<PantryItem> carryoverOnWeekClose(WeekItemClosure input) {
    Objects.requireNonNull(input, "input must not be null");

    LocalDate countedOn = input.manualCountedOn();
    if (countedOn != null && !countedOn.isBefore(input.nextWeekStartDate())) {
      return Optional.of(input.existingPantry());
    }

    boolean manualCountInClosedPeriod =
        countedOn != null && !countedOn.isBefore(input.closedWeekStartDate());

    BigDecimal boughtGrams = BigDecimal.ZERO;
    if (!manualCountInClosedPeriod
        && input.checked()
        && input.quantity() > 0
        && input.quantityCalculated()
        && input.packageGrams().isPresent()
        && input.packageGrams().get().signum() > 0) {
      boughtGrams = input.packageGrams().get().multiply(BigDecimal.valueOf(input.quantity()));
    }

    LocalDate availabilityDate =
        manualCountInClosedPeriod ? countedOn : input.closedWeekStartDate();
    BigDecimal availableBefore =
        input.existingPantry() == null
            ? BigDecimal.ZERO
            : input.existingPantry().availableGramsOn(availabilityDate);

    ConsumptionOutcome consumed =
        consumedInClosedPeriod(
            input.foodId(),
            input.requiredGrams(),
            input.uses(),
            input.closedWeekStartDate(),
            input.nextWeekStartDate(),
            manualCountInClosedPeriod ? countedOn : null,
            input.diaryConsumption());

    BigDecimal remaining =
        boughtGrams
            .add(availableBefore)
            .subtract(consumed.grams())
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
        new PantryItem(
            input.foodId(),
            remaining,
            addedOn,
            expiresOn,
            PantryItemSource.AUTO,
            consumed.source());
    if (candidate.isExpiredOn(input.nextWeekStartDate())) {
      return Optional.empty();
    }
    return Optional.of(candidate);
  }

  private record ConsumptionOutcome(BigDecimal grams, PantryConsumptionSource source) {}

  private static ConsumptionOutcome consumedInClosedPeriod(
      String foodId,
      BigDecimal weeklyRequiredGrams,
      List<ShoppingListItemUse> uses,
      LocalDate closedWeekStartDate,
      LocalDate nextWeekStartDate,
      LocalDate countedOn,
      DiaryFoodConsumption diary) {
    long weeksElapsed =
        Math.max(1L, ChronoUnit.WEEKS.between(closedWeekStartDate, nextWeekStartDate));
    if (diary.isEmpty()) {
      return new ConsumptionOutcome(
          planOnlyConsumedGrams(
              weeklyRequiredGrams,
              uses,
              closedWeekStartDate,
              nextWeekStartDate,
              countedOn,
              weeksElapsed),
          PantryConsumptionSource.PLAN);
    }

    LocalDate effectiveStart = countedOn != null ? countedOn : closedWeekStartDate;
    BigDecimal total = BigDecimal.ZERO;
    boolean usedDiary = false;
    boolean usedPlanFallback = false;

    for (long week = 0; week < weeksElapsed; week++) {
      LocalDate weekStart = closedWeekStartDate.plusWeeks(week);
      LocalDate weekEnd = weekStart.plusDays(6);
      if (weekEnd.isBefore(effectiveStart)) {
        continue;
      }
      LocalDate rangeStart = effectiveStart.isAfter(weekStart) ? effectiveStart : weekStart;
      LocalDate rangeEndExclusive = weekStart.plusWeeks(1);
      if (week == weeksElapsed - 1
          && nextWeekStartDate.isAfter(rangeStart)
          && nextWeekStartDate.isBefore(rangeEndExclusive)) {
        rangeEndExclusive = nextWeekStartDate;
      }

      boolean anyLoggedDay = false;
      boolean anyUnloggedDay = false;
      for (LocalDate day = rangeStart; day.isBefore(rangeEndExclusive); day = day.plusDays(1)) {
        if (diary.hasLogsOn(day)) {
          anyLoggedDay = true;
        } else {
          anyUnloggedDay = true;
        }
      }

      if (!anyLoggedDay) {
        BigDecimal slicePlan =
            !rangeStart.isAfter(weekStart) || uses.isEmpty()
                ? weeklyRequiredGrams
                : consumedGramsFrom(uses, weekStart, rangeStart, rangeEndExclusive);
        total = total.add(slicePlan);
        if (slicePlan.signum() > 0) {
          usedPlanFallback = true;
        }
        continue;
      }

      if (uses.isEmpty() && weeklyRequiredGrams.signum() > 0 && anyUnloggedDay) {
        BigDecimal diarySum = BigDecimal.ZERO;
        for (LocalDate day = rangeStart; day.isBefore(rangeEndExclusive); day = day.plusDays(1)) {
          if (diary.hasLogsOn(day)) {
            diarySum = diarySum.add(diary.gramsOn(day, foodId));
          }
        }
        total = total.add(weeklyRequiredGrams.max(diarySum));
        usedPlanFallback = true;
        if (diarySum.signum() > 0) {
          usedDiary = true;
        }
        continue;
      }

      for (LocalDate day = rangeStart; day.isBefore(rangeEndExclusive); day = day.plusDays(1)) {
        if (diary.hasLogsOn(day)) {
          BigDecimal loggedGrams = diary.gramsOn(day, foodId);
          total = total.add(loggedGrams);
          if (loggedGrams.signum() > 0 || plannedGramsOnDay(uses, day).signum() > 0) {
            usedDiary = true;
          }
        } else {
          BigDecimal plannedGrams = plannedGramsOnDay(uses, day);
          total = total.add(plannedGrams);
          if (plannedGrams.signum() > 0) {
            usedPlanFallback = true;
          }
        }
      }
    }

    PantryConsumptionSource source;
    if (usedDiary && usedPlanFallback) {
      source = PantryConsumptionSource.MIXED;
    } else if (usedDiary) {
      source = PantryConsumptionSource.DIARY;
    } else {
      source = PantryConsumptionSource.PLAN;
    }
    return new ConsumptionOutcome(total, source);
  }

  private static BigDecimal planOnlyConsumedGrams(
      BigDecimal weeklyRequiredGrams,
      List<ShoppingListItemUse> uses,
      LocalDate closedWeekStartDate,
      LocalDate nextWeekStartDate,
      LocalDate countedOn,
      long weeksElapsed) {
    if (countedOn == null) {
      return weeklyRequiredGrams.multiply(BigDecimal.valueOf(weeksElapsed));
    }

    BigDecimal total = BigDecimal.ZERO;
    for (long week = 0; week < weeksElapsed; week++) {
      LocalDate weekStart = closedWeekStartDate.plusWeeks(week);
      LocalDate weekEnd = weekStart.plusDays(6);
      if (weekEnd.isBefore(countedOn)) {
        continue;
      }
      if (!countedOn.isAfter(weekStart) || uses.isEmpty()) {
        total = total.add(weeklyRequiredGrams);
      } else {
        total = total.add(consumedGramsFrom(uses, weekStart, countedOn, nextWeekStartDate));
      }
    }
    return total;
  }

  private static BigDecimal plannedGramsOnDay(List<ShoppingListItemUse> uses, LocalDate date) {
    BigDecimal sum = BigDecimal.ZERO;
    for (ShoppingListItemUse use : uses) {
      if (use.dayOfWeek() == date.getDayOfWeek()) {
        sum = sum.add(use.grams());
      }
    }
    return sum;
  }

  private static BigDecimal consumedGramsFrom(
      List<ShoppingListItemUse> uses,
      LocalDate weekStartDate,
      LocalDate fromDate,
      LocalDate exclusiveEndDate) {
    BigDecimal sum = BigDecimal.ZERO;
    for (ShoppingListItemUse use : uses) {
      LocalDate useDate = weekStartDate.plusDays(use.dayOfWeek().getValue() - 1L);
      if (!useDate.isBefore(fromDate) && useDate.isBefore(exclusiveEndDate)) {
        sum = sum.add(use.grams());
      }
    }
    return sum;
  }
}
