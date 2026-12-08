package dev.diegobarrioh.forma.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.diegobarrioh.forma.domain.PlanOrigin;
import dev.diegobarrioh.forma.domain.PlanStatus;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** Processes one durable request and publishes its terminal state with the corresponding draft. */
@Service
public class PlanRequestDispatcher {

  private static final Logger log = LoggerFactory.getLogger(PlanRequestDispatcher.class);

  private final PlanRequestRepository requests;
  private final PlanGenerationGateway agent;
  private final FoodCatalogService foods;
  private final FoodServingRepository servings;
  private final RecipeService recipes;
  private final FoodTagService tags;
  private final NutritionPlanService plans;
  private final PlanToleranceAuditor auditor;
  private final ObjectMapper json;
  private final TransactionTemplate transactions;
  private final Clock clock;

  public PlanRequestDispatcher(
      PlanRequestRepository requests,
      PlanGenerationGateway agent,
      FoodCatalogService foods,
      FoodServingRepository servings,
      RecipeService recipes,
      NutritionPlanService plans,
      ObjectMapper json,
      TransactionTemplate transactions,
      Clock clock) {
    this(requests, agent, foods, servings, recipes, null, plans, json, transactions, clock);
  }

  @Autowired
  public PlanRequestDispatcher(
      PlanRequestRepository requests,
      PlanGenerationGateway agent,
      FoodCatalogService foods,
      FoodServingRepository servings,
      RecipeService recipes,
      FoodTagService tags,
      NutritionPlanService plans,
      ObjectMapper json,
      TransactionTemplate transactions,
      Clock clock) {
    this.requests = requests;
    this.agent = agent;
    this.foods = foods;
    this.servings = servings;
    this.recipes = recipes;
    this.tags = tags;
    this.plans = plans;
    this.auditor =
        new PlanToleranceAuditor(foods, servings, id -> Optional.of(recipes.findById(id)));
    this.json = json;
    this.transactions = transactions;
    this.clock = clock;
  }

  public void expire(long deadlineSeconds) {
    OffsetDateTime now = OffsetDateTime.now(clock);
    requests.expire(now.minusSeconds(deadlineSeconds), now);
  }

  public void dispatchNext() {
    requests.findNextPending().ifPresent(this::dispatch);
  }

  private void dispatch(PlanRequest request) {
    PlanGenerationCommand command = commandFor(request);
    String payload = agent.snapshot(command);
    if (!requests.claim(
        request.id(), command.catalogVersion(), payload, OffsetDateTime.now(clock))) {
      return;
    }
    try {
      GeneratedNutritionPlan generated = agent.generate(command);
      transactions.executeWithoutResult(
          transaction -> {
            if (!ingest(request, command, payload, generated)) {
              transaction.setRollbackOnly();
            }
          });
    } catch (PlanGenerationException ex) {
      requests.fail(request.id(), "AGENT_ERROR", null, OffsetDateTime.now(clock));
    } catch (RuntimeException ex) {
      // Neither provider messages nor persistence exceptions are safe to log here.
      log.error("No se pudo guardar el borrador generado ({})", ex.getClass().getSimpleName());
      requests.fail(request.id(), "INGEST_ERROR", null, OffsetDateTime.now(clock));
    }
  }

  private PlanGenerationCommand commandFor(PlanRequest request) {
    LocalDate today = LocalDate.now(clock);
    List<PlanCatalogEntry> catalog =
        foods.allFoods().stream()
            .map(
                food -> {
                  var preparation = foods.preparationOf(food.id());
                  List<String> foodTags =
                      tags == null
                          ? List.of()
                          : tags.tagsOf(food.id()).stream().map(Tag::id).toList();
                  return new PlanCatalogEntry(
                      food,
                      preparation == null ? null : preparation.name(),
                      servings.findByFood(food.id()),
                      foodTags);
                })
            .toList();
    return new PlanGenerationCommand(
        request.contractVersion(),
        request.id(),
        today.toString(),
        new PlanGenerationCommand.Person(
            request.sex(),
            request.ageYears(),
            request.weightKg(),
            request.heightCm(),
            request.activityLevel()),
        new PlanGenerationCommand.Goal(request.mainGoal(), request.planObjective()),
        new PlanGenerationCommand.Targets(
            request.planKcal(),
            request.targetProteinG(),
            request.targetCarbsG(),
            request.targetFatG()),
        new PlanGenerationCommand.Training(
            request.trainingDaysPerWeek(), request.trainingWeekdays(), request.equipment()),
        new PlanGenerationCommand.Preferences(
            request.mealsPerDay(), request.dietPattern(), request.cuisineStyle()),
        new PlanGenerationCommand.PlanScope(
            request.blockLengthWeeks(), today.with(TemporalAdjusters.next(DayOfWeek.MONDAY))),
        catalog,
        recipes.findAll());
  }

  private boolean ingest(
      PlanRequest request,
      PlanGenerationCommand command,
      String payload,
      GeneratedNutritionPlan generated) {
    LocalDate start = command.plan().startDate();
    LocalDate end = start.plusWeeks(command.plan().weeks()).minusDays(1);
    NutritionPlan draft =
        new NutritionPlan(
            null,
            request.userId(),
            generated.name(),
            generated.description(),
            request.mainGoal(),
            PlanStatus.DRAFT,
            start,
            end,
            generated.targets(),
            new PlanGeneration(PlanOrigin.AI, payload, metadata(generated)),
            generated.days());

    List<PlanProblem> problems = new ArrayList<>(plans.problemsIn(draft, "plan"));
    if (!command.contractVersion().equals(generated.contractVersion())
        || !command.catalogVersion().equals(generated.catalogVersion())
        || !request.id().equals(generated.planRequestId())) {
      problems.add(new PlanProblem("plan", "La respuesta no corresponde a la petición."));
    }
    int expectedDays = command.plan().weeks() * 7;
    long distinctDays =
        draft.days().stream()
            .filter(day -> day.weekNumber() <= command.plan().weeks() && !day.meals().isEmpty())
            .map(day -> (day.weekNumber() - 1) * 7 + day.dayNumber())
            .distinct()
            .count();
    if (draft.days().size() != expectedDays || distinctDays != expectedDays) {
      problems.add(new PlanProblem("plan.days", "El bloque debe contener un menú para cada día."));
    }
    if (!problems.isEmpty()) {
      requests.fail(
          request.id(),
          "INVALID_PLAN",
          serialize(Map.of("problems", problems)),
          OffsetDateTime.now(clock));
      return true;
    }

    ToleranceAuditReport audit = auditor.audit(draft);
    String report = serialize(Map.of("hasDrift", audit.hasDrift(), "entries", audit.entries()));
    NutritionPlan stored = plans.create(draft);
    // If a concurrent timeout won, roll back the draft with this transaction.
    return requests.complete(request.id(), stored.id(), report, OffsetDateTime.now(clock));
  }

  private String metadata(GeneratedNutritionPlan plan) {
    Map<String, Object> metadata = new LinkedHashMap<>();
    metadata.put("contractVersion", plan.contractVersion());
    metadata.put("catalogVersion", plan.catalogVersion());
    metadata.put("agentModel", plan.agentModel());
    metadata.put("agentGeneratedAt", plan.agentGeneratedAt());
    metadata.put("unmatched", plan.unmatched());
    return serialize(metadata);
  }

  private String serialize(Object value) {
    try {
      return json.writeValueAsString(value);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("No se pudo preparar la auditoría del plan.", e);
    }
  }
}
