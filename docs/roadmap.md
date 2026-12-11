# Forma roadmap

This file is a **record of what has been built**, not a plan of what is coming. When it disagrees with the repository, the repository is right — see `AGENTS.md`.

Last reviewed against the repository: 2026-12-10, at `main` = PR #317.

## How work is tracked

Two eras, and the boundary is sharp.

**Through PR #170 (2026-07-26) — Jira.** Stories carried a `FOR-XXX` key, branches and PR titles led with it, and each story had a spec folder. Those specs are still in `specs/` (125 of them, `FOR-15` .. `FOR-185`) and are still worth reading for the areas they cover: they explain decisions the code alone does not.

**From PR #171 (2026-07-27) onward — the pull request is the unit.** Keeping Jira in sync stopped paying for itself. There is no `FOR-XXX` key on this work and no new spec folder; the PR description carries the intent, the scope and what was deliberately left out, and the commit messages carry the reasoning.

This means: **do not go looking for a Jira story for recent work — there isn't one, and its absence is not a gap.** Do not create spec folders for new work unless asked. Write the reasoning into the PR and the commits instead.

## Sprints 0–7 — delivered

The original plan. All of it shipped; the evidence column is where to look if you need to confirm something rather than trust this table.

| Sprint | Goal | Evidence |
|---|---|---|
| 0 · Product foundation | Make the repository understandable | `README.md`, `docs/vision.md`, `docs/architecture-overview.md`, `docs/domain-model.md`, `docs/ui-guidelines.md`, `docs/prompts/`, `docs/backlog.md` |
| 1 · Technical bootstrap | Runnable skeleton | `backend/`, `frontend/`, `compose.yaml`, `.github/workflows/ci.yml` |
| 2 · Body dashboard | Manual measurements + trends | `frontend/src/pages/MeasurementsPage.tsx`, `frontend/src/pages/DashboardPage.tsx`, `backend/src/main/resources/db/migration/V2__body_measurements.sql` |
| 3 · Training | Running and strength plans | `frontend/src/pages/TrainingPage.tsx`, `backend/src/main/resources/db/migration/V3__training_session_status.sql` |
| 4 · Nutrition | Day templates, meals, macros | `frontend/src/pages/NutritionPage.tsx`, `frontend/src/pages/nutrition/` |
| 5 · Shopping budget | Plan to shopping cost | `frontend/src/pages/ShoppingPage.tsx`, `backend/src/main/resources/db/migration/V4__shopping_products.sql`, `backend/src/main/resources/db/migration/V5__shopping_lists.sql` |
| 6 · Insights | Rule-based weekly recommendations | `backend/src/main/java/dev/diegobarrioh/forma/delivery/insights/WeeklyInsightsResponse.java`, `backend/src/main/resources/db/migration/V10__insight_history.sql` |
| 7 · Withings | Automatic measurement import | `backend/src/main/java/dev/diegobarrioh/forma/adapter/withings/`, `frontend/src/pages/integrations/IntegrationsSection.tsx` |

Two corrections to what the plan said:

- Sprint 1 promised `infra/docker-compose.yml`. The file is **`compose.yaml`, at the repository root**; there is no `infra/` directory.
- Authentication and multi-user isolation were listed as a *later idea*. They shipped — `docs/adr/ADR-012-authentication-and-multi-user-isolation.md`, `frontend/src/auth/`, and seven migrations adding `user_id`. Do not build them again.

## After Sprint 7

The product kept going well past the last sprint in the plan. These are the areas that grew, with the PR ranges to read if you need the reasoning.

**Admin and the real catalog** (#183–#199, #206–#215, #317) — the largest body of work here, and none of it was in the plan. An admin role; a global food catalog read from the database instead of compiled into Java; a store product catalog with barcodes, sizes and availability; Mercadona import, including its published aisles; food groups, tags, servings and equivalences as data; recipes; and mobile layout fixes for catalog detail actions (#317).

**Nutrition, made real** (#192–#221, #226, #229, #289, #299–#301) — meal logging, a plan-following model, a JSON plan format an LLM can write, the real diet imported from a spreadsheet, and a run of fixes replacing invented numbers with endpoints that already existed. Later expanded with «Hoy» showing what is eaten and how much (#289), generating/auditing/reviewing week-by-week and activating AI plans from the account (#299), an editable meal diary by date (#300, `V68`), full weekly view, multi-week plan editor with macros/recipes/daily scaling, and seeded recipes, equivalences and preparation (`V70`, #301).

**Shopping and pantry (Compra)** (#301, #308, #310–#315) — weekly shopping list generated from the active plan, recipes and real store packages with live budget refresh and item removal (#301, `V69`); deterministic product selection preferring convertible packages and week-start updates on regeneration (#308, `V71`); persisted list origin and stale-list warning when the plan or week changes (#310, `V72`); per-item plan usage breakdown showing which days and meals each item covers (#312, `V73`); warning listing plan meals not covered by the list (#313, `V74`); per-unit food weights, Mercadona package parsing, unit-based package counts and warning for items without calculated quantity (#314, `V75`); pantry tracking (`despensa`), food shelf life, weekly rollover deducting leftovers from the previous week, and dual budget (plan cost vs. store spend) (#315, `V76`). Shared-H2 test isolation cleanup landed in #311.

**Public funnel, auth, onboarding and AI plan requests** (#223–#225, #228, #242–#248, #269, #271–#274, #277, #279–#282, #284–#285, #297–#298) — a four-step plan generator on the landing page, an activation modal with empty states that lead somewhere, and a shopping list generated from the active week. Later rebuilt the landing page around the muscle map and stopped promising unbuilt wearable integrations (#242–#243), added lead capture with privacy notice and live calorie target (#244, #247–#248, #298), Google login (#269, `docs/adr/ADR-014-google-login.md`), first-time onboarding wizard (#271), plan-request lifecycle, tolerance auditor and AI plan-agent port/adapter (#273–#274, #277, #279–#282, #284–#285, `docs/adr/ADR-015-plan-request-and-ai-generation.md`, `docs/adr/ADR-016-funnel-to-activated-plan.md`), and explicit-consent GA4 analytics (#297).

**Training** (#232–#239, #296) — muscle silhouettes lit from the worked-muscle map, the week as the page with no scroll, two-column session detail with the real exercise breakdown, real week progression, cycle reset, persisted set logging (`V67`), and progress ring counting completed sets (#296).

**Design system, dashboard and app-wide UI** (#171–#182, #231, #238, #256–#267) — Playwright layout checks, on-demand route loading, routes renamed to English, unified buttons/icon buttons/chips, errors moved into the same notification lane as successes, rounded controls (#256), four concentric macro rings (#257), per-metric chart colors and date navigator (#259–#266), and a preproduction commit banner (#267).

**Accounts** (#222) — seeded data moved onto the real account.

**Platform and CI** (#275, #286–#288) — real PostgreSQL 17 migration verification job in CI (`./gradlew postgresTest`, #275), domain move to `backendtothefuture.com` (#286), `dev:fixtures` contract test (`frontend/src/test/apiFixtures.test.ts`, #287), and README refresh (#288).

One retreat worth knowing about: **goals** were withdrawn from the frontend in #181 and the **backend was kept**. `frontend/src/components/statusLabels.ts` still carries `goalStatus` tones. If you bring goals back, the API is there.

## Not built

- Strava / Garmin import (the landing page stopped promising unbuilt wearable integrations in #242).
- Home Assistant sleep/environment data.
- Public demo mode with synthetic data. `npm run dev:fixtures` is the nearest thing and is development-only.
- Blog series for Backend to the Future.
