package dev.diegobarrioh.forma.application;

import dev.diegobarrioh.forma.domain.FoodItem;
import dev.diegobarrioh.forma.domain.MacroTargets;
import dev.diegobarrioh.forma.domain.MealItem;
import dev.diegobarrioh.forma.domain.NutritionCalculator;
import dev.diegobarrioh.forma.domain.NutritionDayType;
import dev.diegobarrioh.forma.domain.NutritionTotals;
import dev.diegobarrioh.forma.domain.PersonalTargets;
import dev.diegobarrioh.forma.domain.TargetComparison;
import dev.diegobarrioh.forma.domain.UserProfile;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * Working a plan out: grams, macros and effective targets, computed on every read (V53/V54).
 *
 * <p>Nothing here is stored. A plan holds an amount and, sometimes, the portion that amount counts;
 * what that comes to in grams and in macros is answered from today's catalog every time. Correcting
 * a food moves every plan that uses it, and correcting a portion moves every plan that says "one
 * medium banana" — which is what whoever wrote that meant.
 *
 * <p>The macro arithmetic is {@link NutritionCalculator}'s, not a second copy: a resolved line is a
 * food and a number of grams, which is exactly a {@link MealItem}. This is the same per-100g
 * formula that computes a logged meal and a recipe, so a plan and a log built from the same foods
 * agree.
 */
@Service
public class NutritionPlanReader
    implements PlannedDaySource, PlannedMealOwnership, PlannedWeekSource, PlannedMealLookup {

  private final NutritionPlanService plans;
  private final FoodCatalogService foods;
  private final FoodServingRepository servings;
  private final RecipeService recipes;
  private final UserProfileService profiles;
  private final Clock clock;

  public NutritionPlanReader(
      NutritionPlanService plans,
      FoodCatalogService foods,
      FoodServingRepository servings,
      RecipeService recipes,
      UserProfileService profiles,
      Clock clock) {
    this.plans = plans;
    this.foods = foods;
    this.servings = servings;
    this.recipes = recipes;
    this.profiles = profiles;
    this.clock = clock;
  }

  /**
   * The first day of this kind in the user's active plan, worked out.
   *
   * <p>"First" and not "the one for today" because the callers that ask by kind are asking for the
   * shape of a running day, not for a date. A week has three running days and under the seeded plan
   * they carry the same meals; the model no longer requires that, so this returns the earliest and
   * says so rather than pretending the choice does not exist.
   */
  public Optional<ResolvedDay> findDayByType(UUID userId, NutritionDayType type) {
    return plans
        .findActive(userId)
        .flatMap(
            plan ->
                plan.days().stream()
                    .filter(day -> day.dayType() == type)
                    .findFirst()
                    .map(day -> resolve(plan, day)));
  }

  /** The current calendar week's days from the user's active plan, worked out, in order. */
  public List<ResolvedDay> activePlanDays(UUID userId) {
    return activePlanWeek(userId, LocalDate.now(clock)).map(ActivePlanWeek::days).orElse(List.of());
  }

  @Override
  public Optional<ActivePlanWeek> activePlanWeek(UUID userId, LocalDate date) {
    LocalDate target = date != null ? date : LocalDate.now(clock);
    return plans
        .findActive(userId)
        .map(
            plan ->
                new ActivePlanWeek(
                    toPlanInfo(plan), resolveDays(plan, daysForShoppingWeek(plan, target))));
  }

  @Override
  public Optional<PlanInfo> activePlanInfo(UUID userId) {
    return plans.findActive(userId).map(NutritionPlanReader::toPlanInfo);
  }

  @Override
  public Optional<PlanInfo> planInfo(UUID userId, UUID planId) {
    if (planId == null) {
      return Optional.empty();
    }
    return plans.findOptional(userId, planId).map(NutritionPlanReader::toPlanInfo);
  }

  private static PlanInfo toPlanInfo(NutritionPlan plan) {
    return new PlanInfo(plan.id(), plan.name(), plan.updatedAt());
  }

  /**
   * Selects the active plan's days for the calendar week containing {@code date}.
   *
   * <p>When a plan has a {@code startDate} covering {@code date}'s calendar week, returns that
   * week's days. For a 1-week weekly template (or a plan without {@code startDate}), falls back to
   * week 1 so seeded and template plans still drive the weekly shopping list.
   */
  private List<PlanDay> daysForShoppingWeek(NutritionPlan plan, LocalDate date) {
    List<PlanDay> dated = PlanWeekSelector.currentWeek(plan.days(), plan.startDate(), date);
    if (!dated.isEmpty()) {
      return dated;
    }
    boolean isSingleWeek = plan.days().stream().allMatch(day -> day.weekNumber() == 1);
    if (isSingleWeek || plan.startDate() == null) {
      return plan.days().stream().filter(day -> day.weekNumber() == 1).toList();
    }
    return List.of();
  }

  /** A whole plan of this user's, worked out. */
  public List<ResolvedDay> days(UUID userId, UUID planId) {
    NutritionPlan plan = plans.findById(userId, planId);
    return resolveDays(plan, plan.days());
  }

  /** What the plan says about that kind of day: its targets, its meals, what it comes to. */
  @Override
  public Optional<ResolvedDay> dayOfType(UUID userId, NutritionDayType type) {
    return findDayByType(userId, type);
  }

  /**
   * What the active plan says about {@code date}: matches exact calendar date when the plan has a
   * {@code startDate} covering {@code date}, or falls back to week 1's matching weekday for
   * single-week templates / undated plans.
   */
  @Override
  public Optional<ResolvedDay> dayForDate(UUID userId, LocalDate date) {
    if (date == null) {
      return Optional.empty();
    }
    return plans
        .findActive(userId)
        .flatMap(
            plan -> {
              if (plan.startDate() != null) {
                Optional<PlanDay> exact =
                    plan.days().stream()
                        .filter(
                            day ->
                                day.dateWithin(plan.startDate())
                                    .filter(d -> d.equals(date))
                                    .isPresent())
                        .findFirst();
                if (exact.isPresent()) {
                  return exact.map(day -> resolve(plan, day));
                }
              }
              boolean isSingleWeek = plan.days().stream().allMatch(day -> day.weekNumber() == 1);
              if (isSingleWeek || plan.startDate() == null) {
                int targetDayNumber = date.getDayOfWeek().getValue();
                return plan.days().stream()
                    .filter(day -> day.weekNumber() == 1 && day.dayNumber() == targetDayNumber)
                    .findFirst()
                    .map(day -> resolve(plan, day));
              }
              return Optional.empty();
            });
  }

  /** The 7 days of the active plan for the calendar week containing {@code date}. */
  public List<ResolvedDay> weekForDate(UUID userId, LocalDate date) {
    LocalDate target = date != null ? date : LocalDate.now(clock);
    return plans
        .findActive(userId)
        .map(
            plan -> {
              List<PlanDay> dated =
                  PlanWeekSelector.currentWeek(plan.days(), plan.startDate(), target);
              List<PlanDay> selected =
                  !dated.isEmpty()
                      ? dated
                      : (plan.days().stream().allMatch(day -> day.weekNumber() == 1)
                              || plan.startDate() == null)
                          ? plan.days().stream().filter(day -> day.weekNumber() == 1).toList()
                          : List.of();
              List<PlanDay> ordered =
                  selected.stream().sorted(Comparator.comparingInt(PlanDay::dayNumber)).toList();
              return resolveDays(plan, ordered);
            })
        .orElse(List.of());
  }

  /**
   * Whether a planned meal is one of this user's, for the meal log to check before pointing at it.
   */
  @Override
  public boolean ownsPlannedMeal(UUID userId, UUID plannedMealId) {
    return plans.ownsPlannedMeal(userId, plannedMealId);
  }

  @Override
  public Map<UUID, ResolvedMeal> resolvePlannedMeals(UUID userId, Set<UUID> plannedMealIds) {
    if (plannedMealIds == null || plannedMealIds.isEmpty()) {
      return Map.of();
    }
    Map<UUID, PlanMeal> mealsById = plans.findMealsByOwnerAndIds(userId, plannedMealIds);
    if (mealsById.isEmpty()) {
      return Map.of();
    }
    ResolutionContext ctx =
        ResolutionContext.forMeals(mealsById.values(), foods, servings, recipes, profiles);
    Map<UUID, ResolvedMeal> resolved = new HashMap<>(mealsById.size());
    mealsById.forEach((id, meal) -> resolved.put(id, resolve(meal, ctx)));
    return resolved;
  }

  /**
   * Resuelve varios días de un plan compartiendo en memoria la instantánea del catálogo, las
   * raciones referenciadas, las recetas repetidas y el perfil del usuario durante esta única
   * lectura (issue #322).
   */
  private List<ResolvedDay> resolveDays(NutritionPlan plan, List<PlanDay> days) {
    if (days.isEmpty()) {
      return List.of();
    }
    ResolutionContext ctx = ResolutionContext.forDays(days, foods, servings, recipes, profiles);
    return days.stream().map(day -> resolve(plan, day, ctx)).toList();
  }

  private ResolvedDay resolve(NutritionPlan plan, PlanDay day) {
    return resolve(
        plan, day, ResolutionContext.forDays(List.of(day), foods, servings, recipes, profiles));
  }

  private ResolvedDay resolve(NutritionPlan plan, PlanDay day, ResolutionContext ctx) {
    List<ResolvedMeal> meals = day.meals().stream().map(meal -> resolve(meal, ctx)).toList();
    NutritionTotals totals = sum(meals.stream().map(ResolvedMeal::totals).toList());
    MacroTargets targets = effectiveTargets(plan, day, ctx);
    return new ResolvedDay(
        day.dayType(),
        day.weekNumber(),
        day.dayNumber(),
        day.dateWithin(plan.startDate()).orElse(null),
        day.notes(),
        targets,
        totals,
        TargetComparison.of(totals, targets),
        meals);
  }

  private ResolvedMeal resolve(PlanMeal meal, ResolutionContext ctx) {
    List<ResolvedItem> items = meal.items().stream().map(item -> resolve(item, ctx)).toList();
    return new ResolvedMeal(
        meal.id(),
        meal.mealType(),
        meal.name(),
        meal.scheduledTime(),
        meal.optional(),
        meal.instructions(),
        meal.targets(),
        sum(items.stream().map(ResolvedItem::totals).toList()),
        items);
  }

  private ResolvedItem resolve(PlanItem item, ResolutionContext ctx) {
    return item.isRecipe() ? resolveRecipe(item, ctx) : resolveFood(item, ctx);
  }

  private ResolvedItem resolveFood(PlanItem item, ResolutionContext ctx) {
    Optional<FoodItem> food = ctx.foods().findById(item.foodId());
    if (food.isEmpty()) {
      return unresolved(item, item.foodId());
    }
    double grams = gramsOf(item, ctx);
    // MealItem counts whole grams, and a tenth of a gram of oats is not something anybody weighs.
    // Floored at 1 so a very small portion still contributes rather than vanishing.
    NutritionTotals totals =
        NutritionCalculator.itemTotals(
            new MealItem(item.foodId(), Math.max(1, (int) Math.round(grams))), ctx.foods());
    return new ResolvedItem(
            item.foodId(),
            food.get().name(),
            round1(grams),
            totals,
            item.optional(),
            item.preparationNotes(),
            null)
        .withFoodGroup(ctx.foods().foodGroupOf(item.foodId()));
  }

  private ResolvedItem resolveRecipe(PlanItem item, ResolutionContext ctx) {
    Optional<ResolvedRecipe> found = ctx.recipe(item.recipeId());
    if (found.isEmpty()) {
      return unresolved(item, item.recipeId());
    }
    ResolvedRecipe dish = found.get();
    // An amount of a dish counts its servings, so the numbers are its per-serving figures scaled.
    double grams = item.amount() * gramsPerServing(dish);
    NutritionTotals totals = scale(dish.perServing(), item.amount());
    double servingRatio = item.amount() / dish.recipe().servings();
    List<ResolvedItem.IngredientNeed> ingredients =
        dish.recipe().ingredients().stream()
            .map(
                ingredient ->
                    new ResolvedItem.IngredientNeed(
                        ingredient.foodId(),
                        round1(ingredient.grams().doubleValue() * servingRatio)))
            .toList();
    return new ResolvedItem(
            null,
            dish.recipe().name(),
            round1(grams),
            totals,
            item.optional(),
            item.preparationNotes(),
            null,
            ingredients)
        .withFoodGroup(groupOf(dish, ctx));
  }

  /**
   * A dish is drawn as what most of it is: the group of its heaviest ingredient. A chicken and rice
   * bowl is weighed mostly in rice, and that is a fair picture of it; listing every ingredient's
   * group would turn one line into a row of glyphs.
   */
  private String groupOf(ResolvedRecipe dish, ResolutionContext ctx) {
    return dish.recipe().ingredients().stream()
        .max(Comparator.comparing(RecipeIngredient::grams))
        .map(ingredient -> ctx.foods().foodGroupOf(ingredient.foodId()))
        .orElse(null);
  }

  /**
   * How many grams a line comes to.
   *
   * <p>The amount counts whatever the line names: grams when there is no portion, and portions of
   * that portion when there is. A portion that has gone falls back to reading the amount as grams
   * rather than to zero — a plan line that silently weighed nothing would drag the whole day's
   * totals down without saying why.
   */
  private double gramsOf(PlanItem item, ResolutionContext ctx) {
    if (item.servingId() == null) {
      return item.amount();
    }
    FoodServing serving = ctx.serving(item.servingId());
    return serving != null ? item.amount() * serving.grams().doubleValue() : item.amount();
  }

  private static double gramsPerServing(ResolvedRecipe dish) {
    BigDecimal total =
        dish.recipe().ingredients().stream()
            .map(RecipeIngredient::grams)
            .reduce(BigDecimal.ZERO, BigDecimal::add);
    return total.doubleValue() / dish.recipe().servings();
  }

  private static ResolvedItem unresolved(PlanItem item, String id) {
    return new ResolvedItem(
        item.foodId(),
        id,
        0,
        new NutritionTotals(0, 0, 0, 0),
        item.optional(),
        item.preparationNotes(),
        id);
  }

  /**
   * The target that actually applies to a day: its own, or the plan's, or the user's profile.
   *
   * <p>Resolved per macro rather than per level, so a day that fixes only its calories still
   * inherits the rest. Each null means "nothing decided here", which is a different thing from a
   * target of zero (FOR-134) and is exactly why the chain can exist at all.
   *
   * <p>The profile's own figures are the floor (V20, sourced from the Perfil sheet). They are read
   * from where they live rather than copied onto every plan that wants them, so correcting the
   * profile corrects the plan.
   *
   * <p><b>Known gap in that floor.</b> Three of those four figures — base calories, carbohydrates
   * and fat — live in {@code PersonalTargets}, which nothing in the app can write: {@code
   * UserProfileService} carries the record through every update without ever setting it, so V20's
   * seed is its only writer and V23 deletes that row on any install where onboarding has not been
   * completed. Protein is the exception, reachable through {@code DefaultObjectives}. The chain
   * below is correct and will pick those up the moment something can set them; until then the
   * honest answer for a plan with no targets of its own is that nobody has decided one, which is
   * what this returns rather than a number nobody chose (FOR-134).
   */
  private MacroTargets effectiveTargets(NutritionPlan plan, PlanDay day, ResolutionContext ctx) {
    UserProfile profile = ctx.profile();
    PersonalTargets personal = profile.personalTargets();
    Integer profileKcal =
        personal.baseCaloriesKcal() == null ? null : (int) Math.round(personal.baseCaloriesKcal());
    return new MacroTargets(
        firstOf(
            day.targets().calories(),
            middleOf(plan.targets().kcalMin(), plan.targets().kcalMax()),
            profileKcal),
        firstOf(
            day.targets().proteinG(),
            plan.targets().proteinG(),
            profile.defaultObjectives().proteinTargetG()),
        firstOf(day.targets().carbsG(), plan.targets().carbsG(), personal.carbsTargetG()),
        firstOf(day.targets().fatG(), plan.targets().fatG(), personal.fatTargetG()));
  }

  /** A band collapses to its midpoint when a single number is what is being asked for. */
  private static Integer middleOf(Integer min, Integer max) {
    if (min == null) {
      return max;
    }
    if (max == null) {
      return min;
    }
    return (min + max) / 2;
  }

  @SafeVarargs
  private static <T> T firstOf(T... candidates) {
    for (T candidate : candidates) {
      if (candidate != null) {
        return candidate;
      }
    }
    return null;
  }

  private static NutritionTotals sum(List<NutritionTotals> parts) {
    int calories = 0;
    double protein = 0;
    double carbs = 0;
    double fat = 0;
    for (NutritionTotals part : parts) {
      calories += part.calories();
      protein += part.proteinG();
      carbs += part.carbsG();
      fat += part.fatG();
    }
    return new NutritionTotals(calories, round1(protein), round1(carbs), round1(fat));
  }

  private static NutritionTotals scale(NutritionTotals totals, double factor) {
    return new NutritionTotals(
        (int) Math.round(totals.calories() * factor),
        round1(totals.proteinG() * factor),
        round1(totals.carbsG() * factor),
        round1(totals.fatG() * factor));
  }

  private static double round1(double value) {
    return Math.round(value * 10.0) / 10.0;
  }

  /** Caché local a una única lectura de días del plan; nunca sobrevive entre peticiones. */
  private static final class ResolutionContext {
    private final FoodCatalogService.Snapshot foods;
    private final Map<String, FoodServing> servingsById;
    private final RecipeService recipes;
    private final UserProfileService profiles;
    private final Map<String, Optional<ResolvedRecipe>> recipeCache = new HashMap<>();
    private UserProfile profile;

    private ResolutionContext(
        FoodCatalogService.Snapshot foods,
        Map<String, FoodServing> servingsById,
        RecipeService recipes,
        UserProfileService profiles) {
      this.foods = foods;
      this.servingsById = servingsById;
      this.recipes = recipes;
      this.profiles = profiles;
    }

    static ResolutionContext forDays(
        List<PlanDay> days,
        FoodCatalogService foodService,
        FoodServingRepository servingRepository,
        RecipeService recipeService,
        UserProfileService profileService) {
      List<PlanMeal> meals = days.stream().flatMap(day -> day.meals().stream()).toList();
      return forMeals(meals, foodService, servingRepository, recipeService, profileService);
    }

    static ResolutionContext forMeals(
        Collection<PlanMeal> meals,
        FoodCatalogService foodService,
        FoodServingRepository servingRepository,
        RecipeService recipeService,
        UserProfileService profileService) {
      Set<String> servingIds = new HashSet<>();
      for (PlanMeal meal : meals) {
        for (PlanItem item : meal.items()) {
          if (!item.isRecipe() && item.servingId() != null) {
            servingIds.add(item.servingId());
          }
        }
      }
      return new ResolutionContext(
          foodService.snapshot(),
          servingRepository.findAllById(servingIds),
          recipeService,
          profileService);
    }

    FoodCatalogService.Snapshot foods() {
      return foods;
    }

    FoodServing serving(String id) {
      return servingsById.get(id);
    }

    Optional<ResolvedRecipe> recipe(String recipeId) {
      return recipeCache.computeIfAbsent(recipeId, id -> recipes.findOptionalForPlan(id, foods));
    }

    UserProfile profile() {
      if (profile == null) {
        profile = profiles.get();
      }
      return profile;
    }
  }
}
