package dev.diegobarrioh.forma.application;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Persistence and conditional lifecycle transitions for durable plan requests. */
public interface PlanRequestRepository {

  /** Inserts a new request row. The row's {@code id} is the caller's to generate. */
  void insert(PlanRequest request);

  /** Finds a request by id, scoped to no particular user — cross-user isolation is slice 2's. */
  Optional<PlanRequest> findById(UUID id);

  /**
   * The user's currently open request — {@code status} {@code PENDING} or {@code GENERATING},
   * equivalently {@code open_marker IS NOT NULL} — if they have one.
   *
   * <p>At most one row can ever match, enforced by {@code ux_plan_request_user_open} (ADR-015
   * decision 4); this method reads that same invariant rather than re-deriving it, so a caller
   * never has to reason about "what if there were two".
   *
   * @param userId the account to check
   * @return the open request, or empty when the account has none
   */
  Optional<PlanRequest> findOpenByUser(UUID userId);

  Optional<PlanRequest> findLatestByUser(UUID userId);

  Set<UUID> generatedPlanIds(UUID userId);

  Optional<PlanRequest> findNextPending();

  boolean claim(UUID id, String catalogVersion, String payload, OffsetDateTime now);

  boolean complete(UUID id, UUID planId, String report, OffsetDateTime now);

  void fail(UUID id, String code, String report, OffsetDateTime now);

  int expire(OffsetDateTime cutoff, OffsetDateTime now);

  /**
   * Marks every request of this user's that points at this plan as {@code DELETED} (migration V65),
   * clearing {@code nutrition_plan_id} in the same write — called by {@code
   * NutritionPlanService#delete} before the plan itself is removed, so the FK's default {@code
   * RESTRICT} never sees a row still pointing at the plan being deleted.
   *
   * <p>Scoped to {@code userId} as well as {@code planId} for the same reason every other write in
   * this codebase is user-scoped: a plan id alone is not proof of ownership.
   *
   * @return how many rows were marked — 0 is an ordinary answer, not a fault: most plans have no
   *     request at all (created by hand, or a request whose plan was replaced some other way)
   */
  int markDeletedByPlan(UUID userId, UUID planId);
}
