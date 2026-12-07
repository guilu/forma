package dev.diegobarrioh.forma.delivery.nutrition;

import dev.diegobarrioh.forma.application.CurrentUserProvider;
import dev.diegobarrioh.forma.application.HydrationService;
import dev.diegobarrioh.forma.application.MealLogService;
import dev.diegobarrioh.forma.application.NotFoundException;
import dev.diegobarrioh.forma.application.NutritionPlanReader;
import dev.diegobarrioh.forma.delivery.ApiPaths;
import dev.diegobarrioh.forma.domain.NutritionDayType;
import jakarta.validation.Valid;
import java.time.LocalDate;
import java.util.Locale;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Nutrition REST endpoint: {@code GET /api/v1/nutrition/days/{type}} (FOR-34, enriched FOR-105,
 * moved onto real plans by V53/V54) returns the day of that kind from the caller's active plan
 * (targets + ordered meals), with per-meal and per-day macro totals and the target comparison.
 * {@code POST /api/v1/nutrition/log} and {@code GET /api/v1/nutrition/consumption} (FOR-127) log a
 * consumed meal entry and read the day's consumption vs plan target, reusing the same FOR-32
 * calculators — macros only.
 *
 * <p>Thin controller (ADR-001, ADR-005): maps service results to delivery read models, delegating
 * the plan and its arithmetic to {@link NutritionPlanReader}, meal-log use cases to {@link
 * MealLogService}, and hydration use cases to {@link HydrationService} (no business logic here).
 * {@code POST /nutrition/hydration} and {@code GET /nutrition/hydration} (FOR-130) log water intake
 * and read the hydration progress read model (total vs daily goal). An unknown day type yields
 * {@code NOT_FOUND} (404); an unknown meal type or invalid logging input yields {@code
 * VALIDATION_ERROR} (400), both via the FOR-27 {@code GlobalExceptionHandler}. Mounted under {@link
 * ApiPaths#V1}.
 */
@RestController
@RequestMapping(ApiPaths.V1 + "/nutrition")
public class NutritionController {

  private final NutritionPlanReader planReader;
  private final CurrentUserProvider currentUserProvider;
  private final MealLogService mealLogService;
  private final HydrationService hydrationService;

  public NutritionController(
      NutritionPlanReader planReader,
      CurrentUserProvider currentUserProvider,
      MealLogService mealLogService,
      HydrationService hydrationService) {
    this.planReader = planReader;
    this.currentUserProvider = currentUserProvider;
    this.mealLogService = mealLogService;
    this.hydrationService = hydrationService;
  }

  /**
   * Returns the day of this kind from the caller's active plan (V53/V54).
   *
   * <p>An account with no active plan gets an empty day rather than a 404. Before V54 this could
   * only be an unknown day TYPE, which is a client error; now it is far more often "this account
   * has not made a plan yet", which is an ordinary state of the app and not something to report as
   * missing. An unknown type is still a 404, from {@link #parseType}.
   *
   * <p><b>The first-run gate is gone (V58), and it was one opinion too many.</b> It asked {@code
   * firstRunCompleted} — whether the onboarding form had been filled in — to decide whether to show
   * a plan, while {@code /consumption} read the very same plan with no gate at all. The two
   * disagreed on screen: the log card showed today's target while this endpoint swore there was no
   * plan. A plan that has not been started is now a DRAFT, and a DRAFT is invisible to {@code
   * findActive} by construction, so the empty day falls out of the data instead of a second flag
   * that was free to contradict it.
   */
  @GetMapping("/days/{type}")
  public NutritionDayResponse day(@PathVariable String type) {
    NutritionDayType dayType = parseType(type);
    return planReader
        .findDayByType(currentUserProvider.currentUserId(), dayType)
        .map(day -> NutritionDayResponse.from(dayType, day))
        .orElseGet(() -> NutritionDayResponse.empty(dayType));
  }

  /** Returns the planned day matching {@code date} (defaults to today) from the active plan. */
  @GetMapping("/day")
  public NutritionDayResponse dayByDate(
      @RequestParam(value = "date", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
          LocalDate date) {
    LocalDate targetDate = date != null ? date : LocalDate.now();
    return planReader
        .dayForDate(currentUserProvider.currentUserId(), targetDate)
        .map(
            resolved ->
                NutritionDayResponse.from(
                    resolved.dayType() != null ? resolved.dayType() : NutritionDayType.REST,
                    resolved))
        .orElseGet(() -> NutritionDayResponse.empty(NutritionDayType.REST));
  }

  /** Returns all planned days for the calendar week containing {@code date} (defaults to today). */
  @GetMapping("/week")
  public NutritionWeekResponse weekByDate(
      @RequestParam(value = "date", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
          LocalDate date) {
    LocalDate targetDate = date != null ? date : LocalDate.now();
    return NutritionWeekResponse.from(
        targetDate, planReader.weekForDate(currentUserProvider.currentUserId(), targetDate));
  }

  /** Logs a consumed meal entry (catalog food + portions, or free/ad-hoc macros) (FOR-127). */
  @PostMapping("/log")
  @ResponseStatus(HttpStatus.CREATED)
  public MealLogResponse log(@Valid @RequestBody LogMealRequest request) {
    return MealLogResponse.from(mealLogService.log(request.toCommand()));
  }

  /**
   * Day consumption read model: consumed macros vs plan target (FOR-127). Never 404s — an empty day
   * returns zeroed consumption.
   */
  @GetMapping("/consumption")
  public DayConsumptionResponse consumption(
      @RequestParam("date") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
    return DayConsumptionResponse.from(mealLogService.consumption(date));
  }

  @PutMapping("/log/{id}")
  public MealLogResponse updateManual(
      @PathVariable UUID id, @Valid @RequestBody LogMealRequest request) {
    return MealLogResponse.from(mealLogService.updateManual(id, request.toCommand()));
  }

  @DeleteMapping("/log/{id}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void deleteManual(@PathVariable UUID id) {
    mealLogService.deleteManual(id);
  }

  @DeleteMapping("/log/planned/{plannedMealId}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void unmarkPlannedMeal(
      @PathVariable UUID plannedMealId,
      @RequestParam("date") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
    mealLogService.unmarkPlannedMeal(date, plannedMealId);
  }

  /** Logs a water-intake volume for a day (FOR-130). */
  @PostMapping("/hydration")
  @ResponseStatus(HttpStatus.CREATED)
  public WaterIntakeResponse logHydration(@Valid @RequestBody LogWaterIntakeRequest request) {
    return WaterIntakeResponse.from(hydrationService.log(request.toCommand()));
  }

  /**
   * Hydration progress read model: total logged volume vs daily goal (FOR-130). Never 404s — an
   * empty day returns a zeroed total.
   */
  @GetMapping("/hydration")
  public HydrationProgressResponse hydration(
      @RequestParam("date") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
    return HydrationProgressResponse.from(hydrationService.hydrationProgress(date));
  }

  @DeleteMapping("/hydration/glass")
  public HydrationProgressResponse removeHydrationGlass(
      @RequestParam("date") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
    return HydrationProgressResponse.from(hydrationService.removeGlass(date));
  }

  private static NutritionDayType parseType(String type) {
    try {
      return NutritionDayType.valueOf(type.toUpperCase(Locale.ROOT));
    } catch (IllegalArgumentException ex) {
      throw new NotFoundException("Tipo de día de nutrición desconocido: " + type);
    }
  }
}
