package dev.diegobarrioh.forma.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/**
 * Domain unit tests for {@link FoodShelfLife}, {@link PantryItem}, and {@link PantryCalculator}
 * (issue #307): deduction, expiry boundaries, multi-week carryover, perishable expiry, UD packages,
 * uncalculated items, and conservative unknown shelf life.
 */
class PantryCalculatorTest {

  private static final LocalDate WEEK_1 = LocalDate.of(2026, 7, 6);
  private static final LocalDate WEEK_2 = LocalDate.of(2026, 7, 13);
  private static final LocalDate WEEK_3 = LocalDate.of(2026, 7, 20);

  @Test
  void shelfLifeDistinguishesUnknownNonPerishableAndDays() {
    assertThat(FoodShelfLife.unknown().carriesOver()).isFalse();
    assertThat(FoodShelfLife.unknown().isUnknown()).isTrue();
    assertThat(FoodShelfLife.unknown().expiresOn(WEEK_1)).isEmpty();

    assertThat(FoodShelfLife.indefinite().carriesOver()).isTrue();
    assertThat(FoodShelfLife.indefinite().expiresOn(WEEK_1)).isEmpty();

    assertThat(FoodShelfLife.ofDays(5).carriesOver()).isTrue();
    assertThat(FoodShelfLife.ofDays(5).expiresOn(WEEK_1)).contains(LocalDate.of(2026, 7, 11));

    assertThatThrownBy(() -> FoodShelfLife.ofDays(0)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> FoodShelfLife.from(true, 5))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void deductsOnlyNonExpiredStockAtWeekStart() {
    PantryItem valid =
        new PantryItem(
            "oats",
            new BigDecimal("600"),
            WEEK_1,
            LocalDate.of(2026, 7, 20),
            PantryItemSource.AUTO);
    PantryItem expired =
        new PantryItem(
            "salad",
            new BigDecimal("100"),
            WEEK_1,
            LocalDate.of(2026, 7, 11),
            PantryItemSource.AUTO);

    PantryCalculator.Deduction partial =
        PantryCalculator.deduct(new BigDecimal("1000"), valid, WEEK_2);
    assertThat(partial.deductedGrams()).isEqualByComparingTo("600.0");
    assertThat(partial.remainingToBuyGrams()).isEqualByComparingTo("400.0");
    assertThat(partial.isFullyCovered()).isFalse();

    PantryCalculator.Deduction covered =
        PantryCalculator.deduct(new BigDecimal("190"), valid, WEEK_2);
    assertThat(covered.deductedGrams()).isEqualByComparingTo("190.0");
    assertThat(covered.remainingToBuyGrams()).isEqualByComparingTo("0.0");
    assertThat(covered.isFullyCovered()).isTrue();

    PantryCalculator.Deduction ignoredExpired =
        PantryCalculator.deduct(new BigDecimal("300"), expired, WEEK_2);
    assertThat(ignoredExpired.deductedGrams()).isEqualByComparingTo("0.0");
    assertThat(ignoredExpired.remainingToBuyGrams()).isEqualByComparingTo("300.0");
  }

  @Test
  void wheyNonPerishableCarriesOverAcrossMultipleWeeksUntilDepleted() {
    BigDecimal weeklyNeed = new BigDecimal("190.0");
    Optional<BigDecimal> oneKg = Optional.of(new BigDecimal("1000"));
    FoodShelfLife nonPerishable = FoodShelfLife.indefinite();

    // Semana 1: se compra y marca 1 bote (1000 g), se consumen 190 g -> sobran 810 g.
    PantryItem afterW1 =
        PantryCalculator.carryoverOnWeekClose(
                new PantryCalculator.WeekItemClosure(
                    "whey-protein",
                    weeklyNeed,
                    1,
                    true,
                    true,
                    oneKg,
                    null,
                    nonPerishable,
                    WEEK_1,
                    WEEK_2))
            .orElseThrow();
    assertThat(afterW1.grams()).isEqualByComparingTo("810.0");
    assertThat(afterW1.expiresOn()).isNull();
    assertThat(afterW1.source()).isEqualTo(PantryItemSource.AUTO);

    // Semanas 2..5: cubiertas por la despensa (quantity = 0, checked = false), va bajando de 190
    // en 190 -> 620 -> 430 -> 240 -> 50.
    PantryItem current = afterW1;
    LocalDate week = WEEK_2;
    for (String expectedRemaining : new String[] {"620.0", "430.0", "240.0", "50.0"}) {
      LocalDate next = week.plusWeeks(1);
      current =
          PantryCalculator.carryoverOnWeekClose(
                  new PantryCalculator.WeekItemClosure(
                      "whey-protein",
                      weeklyNeed,
                      0,
                      false,
                      true,
                      oneKg,
                      current,
                      nonPerishable,
                      week,
                      next))
              .orElseThrow();
      assertThat(current.grams()).isEqualByComparingTo(expectedRemaining);
      week = next;
    }

    // Semana 6: quedan 50 g y hacen falta 190 g -> hay que comprar 140 g (1 bote).
    PantryCalculator.Deduction week6 = PantryCalculator.deduct(weeklyNeed, current, week);
    assertThat(week6.isFullyCovered()).isFalse();
    assertThat(week6.deductedGrams()).isEqualByComparingTo("50.0");
    assertThat(week6.remainingToBuyGrams()).isEqualByComparingTo("140.0");
  }

  @Test
  void perishableSaladExpiresBeforeNextWeekAndDoesNotCarryOver() {
    Optional<PantryItem> leftover =
        PantryCalculator.carryoverOnWeekClose(
            new PantryCalculator.WeekItemClosure(
                "salad",
                new BigDecimal("150.0"),
                1,
                true,
                true,
                Optional.of(new BigDecimal("250")),
                null,
                FoodShelfLife.ofDays(5),
                WEEK_1,
                WEEK_2));

    assertThat(leftover).isEmpty();
  }

  @Test
  void tenDayPerishableCarriesToWeek2PreservingExpiryAndExpiresByWeek3() {
    FoodShelfLife tenDays = FoodShelfLife.ofDays(10);
    Optional<BigDecimal> tub500 = Optional.of(new BigDecimal("500"));

    // Semana 1 (6 jul): compra 500 g, usa 200 g -> 300 g que caducan el 16 jul (>= 13 jul).
    PantryItem afterW1 =
        PantryCalculator.carryoverOnWeekClose(
                new PantryCalculator.WeekItemClosure(
                    "fresh-cheese",
                    new BigDecimal("200.0"),
                    1,
                    true,
                    true,
                    tub500,
                    null,
                    tenDays,
                    WEEK_1,
                    WEEK_2))
            .orElseThrow();
    assertThat(afterW1.grams()).isEqualByComparingTo("300.0");
    assertThat(afterW1.addedOn()).isEqualTo(WEEK_1);
    assertThat(afterW1.expiresOn()).isEqualTo(LocalDate.of(2026, 7, 16));

    // Semana 2 (13 jul): usa 100 g sin comprar -> quedan 200 g con caducidad 16 jul (< 20 jul).
    Optional<PantryItem> afterW2 =
        PantryCalculator.carryoverOnWeekClose(
            new PantryCalculator.WeekItemClosure(
                "fresh-cheese",
                new BigDecimal("100.0"),
                0,
                false,
                true,
                tub500,
                afterW1,
                tenDays,
                WEEK_2,
                WEEK_3));
    assertThat(afterW2).isEmpty();
  }

  @Test
  void uncheckedUncalculatedUnconvertibleAndUnknownShelfLifeGenerateNoCarryover() {
    FoodShelfLife nonPerishable = FoodShelfLife.indefinite();
    Optional<BigDecimal> oneKg = Optional.of(new BigDecimal("1000"));

    // No marcado como comprado
    assertThat(
            PantryCalculator.carryoverOnWeekClose(
                new PantryCalculator.WeekItemClosure(
                    "rice",
                    new BigDecimal("200"),
                    1,
                    false,
                    true,
                    oneKg,
                    null,
                    nonPerishable,
                    WEEK_1,
                    WEEK_2)))
        .isEmpty();

    // Cantidad sin calcular (#306)
    assertThat(
            PantryCalculator.carryoverOnWeekClose(
                new PantryCalculator.WeekItemClosure(
                    "sweet-potato",
                    new BigDecimal("200"),
                    1,
                    true,
                    false,
                    oneKg,
                    null,
                    FoodShelfLife.ofDays(14),
                    WEEK_1,
                    WEEK_2)))
        .isEmpty();

    // Envase no convertible
    assertThat(
            PantryCalculator.carryoverOnWeekClose(
                new PantryCalculator.WeekItemClosure(
                    "sweet-potato",
                    new BigDecimal("200"),
                    1,
                    true,
                    true,
                    Optional.empty(),
                    null,
                    FoodShelfLife.ofDays(14),
                    WEEK_1,
                    WEEK_2)))
        .isEmpty();

    // Duración desconocida (conservador: nunca se arrastra)
    assertThat(
            PantryCalculator.carryoverOnWeekClose(
                new PantryCalculator.WeekItemClosure(
                    "mystery",
                    new BigDecimal("200"),
                    1,
                    true,
                    true,
                    oneKg,
                    null,
                    FoodShelfLife.unknown(),
                    WEEK_1,
                    WEEK_2)))
        .isEmpty();
  }

  @Test
  void stockExpiringMidWeekCoversOnlyTheUsesUpToItsExpiry() {
    // 400 g de yogur que caducan el miércoles 15: cubren el uso del lunes, no el del jueves.
    PantryItem yogurt =
        new PantryItem(
            "yogurt",
            new BigDecimal("400"),
            WEEK_1,
            LocalDate.of(2026, 7, 15),
            PantryItemSource.AUTO);
    List<ShoppingListItemUse> uses =
        List.of(yogurtUse(DayOfWeek.MONDAY), yogurtUse(DayOfWeek.THURSDAY));

    PantryCalculator.Deduction deduction =
        PantryCalculator.deduct(new BigDecimal("400"), uses, yogurt, WEEK_2);

    assertThat(deduction.deductedGrams()).isEqualByComparingTo("200.0");
    assertThat(deduction.remainingToBuyGrams()).isEqualByComparingTo("200.0");

    // El mismo yogur sin caducidad cubriría la semana entera.
    PantryItem lasting =
        new PantryItem("yogurt", new BigDecimal("400"), WEEK_1, null, PantryItemSource.MANUAL);
    assertThat(
            PantryCalculator.deduct(new BigDecimal("400"), uses, lasting, WEEK_2).isFullyCovered())
        .isTrue();
  }

  @Test
  void manualCorrectionOnThursdayDeductsOnlyThursdayThroughSundayAndDoesNotReAddWeekPurchase() {
    List<ShoppingListItemUse> dailyWhey = weeklyWheyUses();
    LocalDate thursday = WEEK_1.plusDays(3);
    PantryItem counted =
        new PantryItem(
            "whey-protein", new BigDecimal("800"), thursday, null, PantryItemSource.MANUAL);

    // Sin compra marcada en la semana: 800 - (30 + 30 + 25 + 25) = 690 g.
    PantryItem withoutPurchase =
        PantryCalculator.carryoverOnWeekClose(
                wheyClosure(dailyWhey, 0, false, counted, thursday, WEEK_1, WEEK_2))
            .orElseThrow();
    assertThat(withoutPurchase.grams()).isEqualByComparingTo("690.0");
    assertThat(withoutPurchase.source()).isEqualTo(PantryItemSource.AUTO);

    // Con compra de 1 kg marcada en la misma semana: se supone ya contada dentro de los 800 g.
    PantryItem withCheckedPurchase =
        PantryCalculator.carryoverOnWeekClose(
                wheyClosure(dailyWhey, 1, true, counted, thursday, WEEK_1, WEEK_2))
            .orElseThrow();
    assertThat(withCheckedPurchase.grams()).isEqualByComparingTo("690.0");
    assertThat(withCheckedPurchase.source()).isEqualTo(PantryItemSource.AUTO);
  }

  @Test
  void manualCorrectionBoundariesBeforeOnStartAndInNextWeekBehaveConsistently() {
    List<ShoppingListItemUse> dailyWhey = weeklyWheyUses();

    // Corrección hecha ANTES de la semana cerrada (viernes anterior): la compra de WEEK_1 sí cuenta
    // y se descuenta toda WEEK_1 -> 1000 + 100 - 190 = 910 g.
    LocalDate previousFriday = WEEK_1.minusDays(3);
    PantryItem preWeek =
        new PantryItem(
            "whey-protein", new BigDecimal("100"), previousFriday, null, PantryItemSource.MANUAL);
    PantryItem fromPreWeek =
        PantryCalculator.carryoverOnWeekClose(
                wheyClosure(dailyWhey, 1, true, preWeek, previousFriday, WEEK_1, WEEK_2))
            .orElseThrow();
    assertThat(fromPreWeek.grams()).isEqualByComparingTo("910.0");

    // Corrección hecha el lunes de WEEK_1: total físico del lunes, descuenta lunes..domingo (190).
    PantryItem mondayCount =
        new PantryItem(
            "whey-protein", new BigDecimal("800"), WEEK_1, null, PantryItemSource.MANUAL);
    PantryItem fromMonday =
        PantryCalculator.carryoverOnWeekClose(
                wheyClosure(dailyWhey, 1, true, mondayCount, WEEK_1, WEEK_1, WEEK_2))
            .orElseThrow();
    assertThat(fromMonday.grams()).isEqualByComparingTo("610.0");

    // Corrección hecha ya el lunes de WEEK_2 (o después) antes de cerrar WEEK_1: intacta (MANUAL).
    PantryItem nextWeekCount =
        new PantryItem(
            "whey-protein", new BigDecimal("800"), WEEK_2, null, PantryItemSource.MANUAL);
    PantryItem untouched =
        PantryCalculator.carryoverOnWeekClose(
                wheyClosure(dailyWhey, 1, true, nextWeekCount, WEEK_2, WEEK_1, WEEK_2))
            .orElseThrow();
    assertThat(untouched).isEqualTo(nextWeekCount);
  }

  @Test
  void manualCorrectionAcrossSkippedWeeksDeductsPartialCorrectionWeekPlusFullLaterWeeks() {
    List<ShoppingListItemUse> dailyWhey = weeklyWheyUses();
    LocalDate week4 = WEEK_1.plusWeeks(3);

    // Corregido el jueves de WEEK_1 -> jueves..domingo de W1 (110) + W2 (190) + W3 (190) = 490 g.
    LocalDate thursdayW1 = WEEK_1.plusDays(3);
    PantryItem countW1 =
        new PantryItem(
            "whey-protein", new BigDecimal("800"), thursdayW1, null, PantryItemSource.MANUAL);
    PantryItem afterW1Count =
        PantryCalculator.carryoverOnWeekClose(
                wheyClosure(dailyWhey, 1, true, countW1, thursdayW1, WEEK_1, week4))
            .orElseThrow();
    assertThat(afterW1Count.grams()).isEqualByComparingTo("310.0");

    // Corregido el jueves de WEEK_2 -> ignora W1, resta jueves..domingo de W2 (110) + W3 (190) =
    // 300.
    LocalDate thursdayW2 = WEEK_2.plusDays(3);
    PantryItem countW2 =
        new PantryItem(
            "whey-protein", new BigDecimal("800"), thursdayW2, null, PantryItemSource.MANUAL);
    PantryItem afterW2Count =
        PantryCalculator.carryoverOnWeekClose(
                wheyClosure(dailyWhey, 1, true, countW2, thursdayW2, WEEK_1, week4))
            .orElseThrow();
    assertThat(afterW2Count.grams()).isEqualByComparingTo("500.0");
  }

  @Test
  void manualCorrectionPreservesOriginalAddedOnExpiryAndFallsBackWithoutUses() {
    LocalDate thursday = WEEK_1.plusDays(3);
    PantryItem cheese =
        new PantryItem(
            "fresh-cheese",
            new BigDecimal("400"),
            WEEK_1,
            LocalDate.of(2026, 7, 16),
            PantryItemSource.MANUAL);
    List<ShoppingListItemUse> uses =
        List.of(use(DayOfWeek.MONDAY, "100"), use(DayOfWeek.FRIDAY, "100"));

    // Conserva addedOn/expiresOn originales (6 jul -> 16 jul) y solo descuenta el viernes (100 g).
    PantryItem carried =
        PantryCalculator.carryoverOnWeekClose(cheeseClosure(uses, 1, true, cheese, thursday))
            .orElseThrow();
    assertThat(carried.grams()).isEqualByComparingTo("300.0");
    assertThat(carried.addedOn()).isEqualTo(WEEK_1);
    assertThat(carried.expiresOn()).isEqualTo(LocalDate.of(2026, 7, 16));

    // Sin usos detallados por día, cae de forma conservadora al consumo semanal completo (200 g).
    PantryItem conservativeFallback =
        PantryCalculator.carryoverOnWeekClose(cheeseClosure(List.of(), 0, false, cheese, thursday))
            .orElseThrow();
    assertThat(conservativeFallback.grams()).isEqualByComparingTo("200.0");
    assertThat(conservativeFallback.consumptionSource()).isEqualTo(PantryConsumptionSource.PLAN);
  }

  @Test
  void skippingPlannedChickenMealLeaves150GramsMoreInPantryThanEatingIt() {
    // Plan pide 150 g de pollo el lunes y 150 g el jueves (300 g/semana).
    // Envase de 500 g comprado en semana 1, duración 10 días para permitir arrastre a semana 2.
    List<ShoppingListItemUse> chickenUses =
        List.of(
            new ShoppingListItemUse(
                DayOfWeek.MONDAY, MealType.LUNCH, "Comida", null, new BigDecimal("150")),
            new ShoppingListItemUse(
                DayOfWeek.THURSDAY, MealType.DINNER, "Cena", null, new BigDecimal("150")));
    LocalDate monday = WEEK_1;
    LocalDate thursday = WEEK_1.plusDays(3);

    // El jueves tiene otro registro en el diario, pero la cena de pollo NO se marcó (saltada).
    DiaryFoodConsumption skippedDinner =
        DiaryFoodConsumption.builder()
            .addConsumption(monday, "chicken", new BigDecimal("150"))
            .recordLoggedDate(thursday)
            .build();
    // Caso de control: ambas comidas marcadas en el diario.
    DiaryFoodConsumption ateBoth =
        DiaryFoodConsumption.builder()
            .addConsumption(monday, "chicken", new BigDecimal("150"))
            .addConsumption(thursday, "chicken", new BigDecimal("150"))
            .build();

    PantryItem whenSkipped =
        PantryCalculator.carryoverOnWeekClose(chickenClosure(chickenUses, skippedDinner))
            .orElseThrow();
    PantryItem whenEaten =
        PantryCalculator.carryoverOnWeekClose(chickenClosure(chickenUses, ateBoth)).orElseThrow();

    assertThat(whenSkipped.grams()).isEqualByComparingTo("350.0");
    assertThat(whenEaten.grams()).isEqualByComparingTo("200.0");
    assertThat(whenSkipped.grams().subtract(whenEaten.grams())).isEqualByComparingTo("150.0");
    assertThat(whenSkipped.consumptionSource()).isEqualTo(PantryConsumptionSource.DIARY);
    assertThat(whenEaten.consumptionSource()).isEqualTo(PantryConsumptionSource.DIARY);
  }

  @Test
  void outOfPlanRiceEntryDeducts200GramsFromPantryAndMixedDaysFallbackToPlan() {
    // 1) Arroz fuera del plan (no estaba en la lista cerrada, solo en despensa con 500 g).
    PantryItem existingRice =
        new PantryItem(
            "rice", new BigDecimal("500"), WEEK_1.minusWeeks(1), null, PantryItemSource.AUTO);
    DiaryFoodConsumption extraRice =
        DiaryFoodConsumption.builder()
            .addConsumption(WEEK_1.plusDays(2), "rice", new BigDecimal("200"))
            .build();

    PantryItem afterOutOfPlan =
        PantryCalculator.carryoverOnWeekClose(
                new PantryCalculator.WeekItemClosure(
                    "rice",
                    BigDecimal.ZERO,
                    List.of(),
                    0,
                    false,
                    false,
                    Optional.empty(),
                    existingRice,
                    null,
                    FoodShelfLife.indefinite(),
                    WEEK_1,
                    WEEK_2,
                    extraRice))
            .orElseThrow();

    assertThat(afterOutOfPlan.grams()).isEqualByComparingTo("300.0");
    assertThat(afterOutOfPlan.addedOn()).isEqualTo(WEEK_1.minusWeeks(1));
    assertThat(afterOutOfPlan.consumptionSource()).isEqualTo(PantryConsumptionSource.DIARY);

    // 2) Semana mixta: lunes registrado con 200 g de arroz fuera del plan, miércoles sin registros
    //    (cae al plan: 100 g). Total consumido = 300 g de 1000 g comprados -> 700 g (MIXED).
    List<ShoppingListItemUse> riceUses =
        List.of(
            new ShoppingListItemUse(
                DayOfWeek.WEDNESDAY, MealType.LUNCH, "Comida", null, new BigDecimal("100")));
    DiaryFoodConsumption mondayExtra =
        DiaryFoodConsumption.builder()
            .addConsumption(WEEK_1, "rice", new BigDecimal("200"))
            .build();

    PantryItem mixed =
        PantryCalculator.carryoverOnWeekClose(
                new PantryCalculator.WeekItemClosure(
                    "rice",
                    new BigDecimal("100"),
                    riceUses,
                    1,
                    true,
                    true,
                    Optional.of(new BigDecimal("1000")),
                    null,
                    null,
                    FoodShelfLife.indefinite(),
                    WEEK_1,
                    WEEK_2,
                    mondayExtra))
            .orElseThrow();

    assertThat(mixed.grams()).isEqualByComparingTo("700.0");
    assertThat(mixed.consumptionSource()).isEqualTo(PantryConsumptionSource.MIXED);
  }

  @Test
  void midWeekManualCorrectionCombinesWithDiaryIgnoringLogsBeforeCountDate() {
    List<ShoppingListItemUse> dailyWhey = weeklyWheyUses();
    LocalDate thursday = WEEK_1.plusDays(3);
    PantryItem counted =
        new PantryItem(
            "whey-protein", new BigDecimal("800"), thursday, null, PantryItemSource.MANUAL);

    // Martes (antes de la corrección): 100 g en diario -> debe ignorarse.
    // Jueves (día de corrección): registrado sin whey -> 0 g.
    // Viernes: registrado con 30 g -> 30 g.
    // Sábado y domingo: sin registros -> caen al plan (25 + 25 = 50 g).
    // Total desde jueves: 0 + 30 + 25 + 25 = 80 g -> 800 - 80 = 720 g (MIXED).
    DiaryFoodConsumption diary =
        DiaryFoodConsumption.builder()
            .addConsumption(WEEK_1.plusDays(1), "whey-protein", new BigDecimal("100"))
            .recordLoggedDate(thursday)
            .addConsumption(WEEK_1.plusDays(4), "whey-protein", new BigDecimal("30"))
            .build();

    PantryItem carried =
        PantryCalculator.carryoverOnWeekClose(
                new PantryCalculator.WeekItemClosure(
                    "whey-protein",
                    new BigDecimal("190.0"),
                    dailyWhey,
                    1,
                    true,
                    true,
                    Optional.of(new BigDecimal("1000")),
                    counted,
                    thursday,
                    FoodShelfLife.indefinite(),
                    WEEK_1,
                    WEEK_2,
                    diary))
            .orElseThrow();

    assertThat(carried.grams()).isEqualByComparingTo("720.0");
    assertThat(carried.source()).isEqualTo(PantryItemSource.AUTO);
    assertThat(carried.consumptionSource()).isEqualTo(PantryConsumptionSource.MIXED);
  }

  @Test
  void perishableStillExpiresEvenWhenSkippedInDiary() {
    List<ShoppingListItemUse> saladUses =
        List.of(
            new ShoppingListItemUse(
                DayOfWeek.THURSDAY, MealType.DINNER, "Cena", null, new BigDecimal("150")));
    DiaryFoodConsumption skippedThursday =
        DiaryFoodConsumption.builder().recordLoggedDate(WEEK_1.plusDays(3)).build();

    Optional<PantryItem> leftover =
        PantryCalculator.carryoverOnWeekClose(
            new PantryCalculator.WeekItemClosure(
                "salad",
                new BigDecimal("150"),
                saladUses,
                1,
                true,
                true,
                Optional.of(new BigDecimal("250")),
                null,
                null,
                FoodShelfLife.ofDays(5),
                WEEK_1,
                WEEK_2,
                skippedThursday));

    assertThat(leftover).isEmpty();
  }

  private static PantryCalculator.WeekItemClosure chickenClosure(
      List<ShoppingListItemUse> uses, DiaryFoodConsumption diary) {
    return new PantryCalculator.WeekItemClosure(
        "chicken",
        new BigDecimal("300"),
        uses,
        1,
        true,
        true,
        Optional.of(new BigDecimal("500")),
        null,
        null,
        FoodShelfLife.ofDays(10),
        WEEK_1,
        WEEK_2,
        diary);
  }

  /**
   * 190 g/semana repartidos de lunes a domingo: L-X = 80 g (30+25+25), J-D = 110 g (30+30+25+25).
   */
  private static List<ShoppingListItemUse> weeklyWheyUses() {
    int[] gramsByDay = {30, 25, 25, 30, 30, 25, 25};
    return IntStream.range(0, gramsByDay.length)
        .mapToObj(i -> use(DayOfWeek.of(i + 1), Integer.toString(gramsByDay[i])))
        .toList();
  }

  private static PantryCalculator.WeekItemClosure cheeseClosure(
      List<ShoppingListItemUse> uses,
      int quantity,
      boolean checked,
      PantryItem cheese,
      LocalDate manualCountedOn) {
    return new PantryCalculator.WeekItemClosure(
        "fresh-cheese",
        new BigDecimal("200"),
        uses,
        quantity,
        checked,
        true,
        Optional.of(new BigDecimal("500")),
        cheese,
        manualCountedOn,
        FoodShelfLife.ofDays(10),
        WEEK_1,
        WEEK_2);
  }

  private static PantryCalculator.WeekItemClosure wheyClosure(
      List<ShoppingListItemUse> uses,
      int quantity,
      boolean checked,
      PantryItem existing,
      LocalDate manualCountedOn,
      LocalDate closedWeek,
      LocalDate nextWeek) {
    return new PantryCalculator.WeekItemClosure(
        "whey-protein",
        new BigDecimal("190.0"),
        uses,
        quantity,
        checked,
        true,
        Optional.of(new BigDecimal("1000")),
        existing,
        manualCountedOn,
        FoodShelfLife.indefinite(),
        closedWeek,
        nextWeek);
  }

  private static ShoppingListItemUse use(DayOfWeek day, String grams) {
    return new ShoppingListItemUse(
        day, MealType.POST_WORKOUT, "Post-entreno", null, new BigDecimal(grams));
  }

  private static ShoppingListItemUse yogurtUse(DayOfWeek day) {
    return new ShoppingListItemUse(day, MealType.SNACK, "Merienda", null, new BigDecimal("200"));
  }
}
