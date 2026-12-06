package dev.diegobarrioh.forma.application;

import dev.diegobarrioh.forma.domain.ActivityLevel;
import dev.diegobarrioh.forma.domain.CuisineStyle;
import dev.diegobarrioh.forma.domain.DietPattern;
import dev.diegobarrioh.forma.domain.MainGoal;
import dev.diegobarrioh.forma.domain.PlanObjective;
import dev.diegobarrioh.forma.domain.PlanRequestStatus;
import dev.diegobarrioh.forma.domain.Sex;
import dev.diegobarrioh.forma.domain.TrainingEquipment;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Set;
import java.util.UUID;

/**
 * A durable, structured record of what somebody asked a plan to do for them (ADR-015, migration
 * V63). One row per request — never overwritten, never resurrected; a retry is a new row (ADR-015
 * decision 2).
 *
 * <p>The inputs are frozen at capture. Dispatch adds the catalog and outbound payload; ingest
 * records the plan and its audit. The programme fields describe one four-week block (ADR-015).
 *
 * @param mainGoal the profile's standing goal (what an accepted plan later writes to {@code
 *     nutrition_plan.objective})
 * @param planObjective this plan's clinical objective — the one carrying {@link
 *     PlanObjective#factor()}, resolved from an explicit {@code
 *     dev.diegobarrioh.forma.domain.PlanDirection} answer, never derived from {@code mainGoal}
 *     (ADR-015 decision 5, amended)
 * @param trainingWeekdays {@code null} means nobody said (the wizard step is optional); an empty
 *     set is a different, deliberate answer
 * @param equipment {@code null} means nobody said; sent to the agent as context (ADR-015 decision
 *     11)
 * @param planKcal {@link dev.diegobarrioh.forma.domain.EnergyRequirement#planKcal()}, frozen once
 *     and never recomputed (ADR-015 decision 7) — audit, not a target
 * @param blockLengthWeeks the requested block's length in weeks — what {@code plan.weeks} means in
 *     the outbound contract (the block's length, never the programme's twelve); always {@code 4}
 *     today (ADR-015 decision 14)
 * @param blockNumber which of the programme's three four-week blocks this request is for, 1-3;
 *     always {@code 1} today — nothing yet decides a request is for block 2 or 3 (ADR-015 decision
 *     14)
 * @param nextReviewDate the next review's date, and nothing else — no alert, no measurement, no
 *     regeneration reads or writes this in this slice (ADR-015 decision 14); {@code null} until a
 *     later slice fixes the block's start date and can compute it
 * @param nutritionPlanId {@code null} until {@link PlanRequestStatus#READY}
 */
public record PlanRequest(
    UUID id,
    UUID userId,
    PlanRequestStatus status,
    String contractVersion,
    String catalogVersion,
    Sex sex,
    int ageYears,
    double weightKg,
    double heightCm,
    ActivityLevel activityLevel,
    MainGoal mainGoal,
    PlanObjective planObjective,
    int trainingDaysPerWeek,
    Set<DayOfWeek> trainingWeekdays,
    Set<TrainingEquipment> equipment,
    int mealsPerDay,
    DietPattern dietPattern,
    CuisineStyle cuisineStyle,
    int planKcal,
    Double targetProteinG,
    Double targetCarbsG,
    Double targetFatG,
    int blockLengthWeeks,
    int blockNumber,
    LocalDate nextReviewDate,
    String requestPayload,
    String validationReport,
    UUID nutritionPlanId,
    String failureCode,
    String failureDetail,
    int attemptCount,
    OffsetDateTime requestedAt,
    OffsetDateTime dispatchedAt,
    OffsetDateTime completedAt,
    OffsetDateTime updatedAt) {}
