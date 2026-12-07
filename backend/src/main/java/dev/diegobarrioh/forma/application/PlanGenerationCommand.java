package dev.diegobarrioh.forma.application;

import dev.diegobarrioh.forma.domain.ActivityLevel;
import dev.diegobarrioh.forma.domain.CuisineStyle;
import dev.diegobarrioh.forma.domain.DietPattern;
import dev.diegobarrioh.forma.domain.MainGoal;
import dev.diegobarrioh.forma.domain.PlanObjective;
import dev.diegobarrioh.forma.domain.Sex;
import dev.diegobarrioh.forma.domain.TrainingEquipment;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Everything {@link PlanGenerationGateway#generate} sends the plan agent — the outbound half of
 * {@code docs/FORMA_Contrato_Agente_Plan.md} ("La petición"), as FORMA's own types (ADR-004: no
 * provider JSON, no HTTP type crosses this boundary). Grouped the way the contract document groups
 * it ({@code person}/{@code goal}/{@code targets}/{@code training}/{@code preferences}/{@code
 * plan}) rather than as one flat record, mirroring how {@code delivery/plan/NutritionPlanRequest}
 * nests {@code Targets}/{@code Generation}/{@code Day}/{@code Meal}/{@code Item}.
 *
 * <p>The dispatcher uses the requested block length and chooses its calendar start when
 * dispatching. The wire format represents absent weekday and equipment answers as empty sets.
 *
 * @param contractVersion which shape of this message is being spoken; {@code "1"} today (ADR-015
 *     decision 13)
 * @param planRequestId the {@code plan_request} row this asks on behalf of; echoed back unchanged
 *     by the agent so the response can be matched to the request that caused it
 * @param catalogVersion which snapshot of the food catalog travels in {@link #catalog}
 */
public record PlanGenerationCommand(
    String contractVersion,
    UUID planRequestId,
    String catalogVersion,
    Person person,
    Goal goal,
    Targets targets,
    Training training,
    Preferences preferences,
    PlanScope plan,
    List<PlanCatalogEntry> catalog,
    List<ResolvedRecipe> recipes) {

  public PlanGenerationCommand(
      String contractVersion,
      UUID planRequestId,
      String catalogVersion,
      Person person,
      Goal goal,
      Targets targets,
      Training training,
      Preferences preferences,
      PlanScope plan,
      List<PlanCatalogEntry> catalog) {
    this(
        contractVersion,
        planRequestId,
        catalogVersion,
        person,
        goal,
        targets,
        training,
        preferences,
        plan,
        catalog,
        List.of());
  }

  public PlanGenerationCommand {
    if (contractVersion == null || contractVersion.isBlank()) {
      throw new IllegalArgumentException("contractVersion must not be blank");
    }
    Objects.requireNonNull(planRequestId, "planRequestId must not be null");
    if (catalogVersion == null || catalogVersion.isBlank()) {
      throw new IllegalArgumentException("catalogVersion must not be blank");
    }
    Objects.requireNonNull(person, "person must not be null");
    Objects.requireNonNull(goal, "goal must not be null");
    Objects.requireNonNull(targets, "targets must not be null");
    Objects.requireNonNull(training, "training must not be null");
    Objects.requireNonNull(preferences, "preferences must not be null");
    Objects.requireNonNull(plan, "plan must not be null");
    catalog = catalog == null ? List.of() : List.copyOf(catalog);
    recipes = recipes == null ? List.of() : List.copyOf(recipes);
  }

  public record Person(
      Sex sex, int ageYears, double weightKg, double heightCm, ActivityLevel activityLevel) {}

  /**
   * Two objectives, not one — see {@code PlanRequest}'s own javadoc for why (ADR-015 decision 5).
   */
  public record Goal(MainGoal mainGoal, PlanObjective planObjective) {}

  /** {@code planKcal} is already computed and frozen; the agent must not recompute it. */
  public record Targets(int planKcal, Double proteinG, Double carbsG, Double fatG) {}

  public record Training(
      int daysPerWeek, Set<DayOfWeek> weekdays, Set<TrainingEquipment> equipment) {
    public Training {
      weekdays = weekdays == null ? Set.of() : Set.copyOf(weekdays);
      equipment = equipment == null ? Set.of() : Set.copyOf(equipment);
    }
  }

  public record Preferences(int mealsPerDay, DietPattern dietPattern, CuisineStyle cuisineStyle) {}

  /** How many weeks to write, and where day 1 of week 1 falls. */
  public record PlanScope(int weeks, LocalDate startDate) {}
}
