package dev.diegobarrioh.forma.application;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Scales one day's food quantities proportionally so its calculated calories approach the day's
 * effective calorie target (or an explicit override).
 *
 * <p>Kept separate from {@link NutritionPlanService} because {@link NutritionPlanReader} already
 * depends on {@link NutritionPlanService} and owns the macro/calorie resolution across foods,
 * servings and recipes.
 */
@Service
public class PlanDayScalingService {

  private final NutritionPlanService plans;
  private final NutritionPlanReader reader;

  public PlanDayScalingService(NutritionPlanService plans, NutritionPlanReader reader) {
    this.plans = plans;
    this.reader = reader;
  }

  /**
   * Scales the items of {@code (weekNumber, dayNumber)} in {@code planId} to match {@code
   * overrideTargetKcal} if provided, or the day's effective calorie target otherwise.
   */
  public NutritionPlan scaleDayToTarget(
      UUID userId, UUID planId, int weekNumber, int dayNumber, Integer overrideTargetKcal) {
    NutritionPlan plan = plans.findById(userId, planId);
    PlanDay targetDay =
        plan.days().stream()
            .filter(d -> d.weekNumber() == weekNumber && d.dayNumber() == dayNumber)
            .findFirst()
            .orElseThrow(
                () ->
                    new NotFoundException(
                        "No existe el día " + dayNumber + " de la semana " + weekNumber));

    ResolvedDay resolved =
        reader.days(userId, planId).stream()
            .filter(d -> d.weekNumber() == weekNumber && d.dayNumber() == dayNumber)
            .findFirst()
            .orElseThrow(
                () ->
                    new NotFoundException(
                        "No existe el día " + dayNumber + " de la semana " + weekNumber));

    Integer targetKcal =
        overrideTargetKcal != null ? overrideTargetKcal : resolved.targets().calories();
    if (targetKcal == null || targetKcal <= 0) {
      throw new ValidationException("El día no tiene un objetivo calórico positivo para cuadrar.");
    }

    int currentKcal = resolved.totals().calories();
    if (currentKcal <= 0) {
      throw new ValidationException("El día no tiene calorías calculadas para escalar.");
    }

    double fixedKcal = 0;
    double scalableKcal = 0;
    for (int m = 0; m < targetDay.meals().size() && m < resolved.meals().size(); m++) {
      PlanMeal planMeal = targetDay.meals().get(m);
      ResolvedMeal resolvedMeal = resolved.meals().get(m);
      for (int i = 0; i < planMeal.items().size() && i < resolvedMeal.items().size(); i++) {
        PlanItem item = planMeal.items().get(i);
        int itemKcal = resolvedMeal.items().get(i).totals().calories();
        if (!item.isRecipe() && item.servingId() == null) {
          scalableKcal += itemKcal;
        } else {
          fixedKcal += itemKcal;
        }
      }
    }

    boolean scaleGramsOnly = scalableKcal > 0;
    double factor =
        scaleGramsOnly && targetKcal > fixedKcal
            ? (targetKcal - fixedKcal) / scalableKcal
            : (double) targetKcal / currentKcal;

    List<PlanMeal> scaledMeals = new ArrayList<>(targetDay.meals().size());
    for (PlanMeal meal : targetDay.meals()) {
      List<PlanItem> scaledItems = new ArrayList<>(meal.items().size());
      for (PlanItem item : meal.items()) {
        double nextAmount = item.amount();
        if (scaleGramsOnly) {
          if (!item.isRecipe() && item.servingId() == null) {
            nextAmount = Math.max(5.0, Math.round((item.amount() * factor) / 5.0) * 5.0);
          }
        } else if (item.isRecipe()) {
          nextAmount = Math.max(0.5, Math.round((item.amount() * factor) * 2.0) / 2.0);
        }
        scaledItems.add(
            new PlanItem(
                null,
                item.foodId(),
                item.recipeId(),
                item.servingId(),
                nextAmount,
                item.preparationNotes(),
                item.optional()));
      }
      scaledMeals.add(
          new PlanMeal(
              null,
              meal.mealType(),
              meal.name(),
              meal.scheduledTime(),
              meal.targets(),
              meal.instructions(),
              meal.optional(),
              scaledItems));
    }

    List<PlanDay> updatedDays =
        plan.days().stream()
            .map(
                day ->
                    day.weekNumber() == weekNumber && day.dayNumber() == dayNumber
                        ? new PlanDay(
                            null,
                            day.weekNumber(),
                            day.dayNumber(),
                            day.dayType(),
                            day.targets(),
                            day.notes(),
                            scaledMeals)
                        : day)
            .toList();

    NutritionPlan updatedPlan =
        new NutritionPlan(
            plan.id(),
            plan.userId(),
            plan.name(),
            plan.description(),
            plan.objective(),
            plan.status(),
            plan.startDate(),
            plan.endDate(),
            plan.targets(),
            plan.generation(),
            updatedDays);

    return plans.update(userId, planId, updatedPlan);
  }
}
