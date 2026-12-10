# AGENTS.md

This file is the entry point for AI coding agents working on FORMA.

## Project

FORMA is a personal health and fitness planning application. It combines body composition, training, nutrition, shopping, insights and external integrations into one explainable MVP.

Repository: `guilu/forma`
Jira project: `FOR` — used for stories up to PR #170 only; see "How work arrives" below.

## Current repository status

The bootstrap phase is over. Backend, frontend, database, Docker Compose environment and CI all exist and are in daily use; the application is being built feature by feature on top of them.

**This section describes what exists, not what is planned. Repository state has priority over roadmap/spec intent.** Specs describe the target for a story; the repository describes reality. If they differ, document the gap and do not invent missing code. Inspect the repository before assuming any component exists — including anything this file claims.

| Component | Where it lives |
|---|---|
| Backend | `backend/` — Gradle, hexagonal packages under `dev.diegobarrioh.forma` |
| Frontend | `frontend/` — Vite + React, CSS Modules |
| Migrations | `backend/src/main/resources/db/migration/` — Flyway. Check the directory for the highest version; do not assume a fixed number from docs |
| Local environment | `compose.yaml` — Postgres + backend + frontend |
| CI | `.github/workflows/ci.yml` |
| Story specs | `specs/FOR-XXX/` |

## Project stack

Versions below are the ones the build files actually pin. Check the file named in each row before relying on a number here.

| Layer | Version | Source of truth |
|---|---|---|
| Java | 21 | `backend/build.gradle` (`languageVersion`) |
| Spring Boot | 3.3.5 | `backend/build.gradle` |
| Gradle | 8.14.1 (wrapper) | `backend/gradle/wrapper/gradle-wrapper.properties` |
| Node.js | 22 in CI | `.github/workflows/ci.yml` |
| React | 19 | `frontend/package.json` |
| TypeScript | 5.7 | `frontend/package.json` |
| Vite | 6 | `frontend/package.json` |
| Vitest | 3 | `frontend/package.json` |
| Playwright | 1.62 | `frontend/package.json` |
| PostgreSQL | 17 | `compose.yaml` |

Do not store technical configuration decisions in `.ai/`. The `.ai/` directory is shared context for agents, not the source of truth for stack versions or executable commands.

## Verification guidance

Run the checks that match what you touched.

CI runs four independent jobs (`.github/workflows/ci.yml`): **Backend build & test**, **Frontend build & test**,
**Postgres migration verification** and **Nginx proxy headers**. `./gradlew build` and the frontend commands below
cover the first two. The other two need PostgreSQL 17 or Docker and are not part of `./gradlew build` or
`npm test`: one runs `./gradlew postgresTest` to apply every Flyway migration against a real PostgreSQL 17 (H2's
PostgreSQL mode is a compatibility layer, not Postgres — it silently accepts and rejects different things), and
the other runs `frontend/nginx/test/forwarded-headers.test.sh` against the real `frontend/nginx.conf` in Docker.
A green `./gradlew build` alone does not guarantee those two will pass.

**Backend** (from `backend/`):

```bash
./gradlew build          # compiles, runs H2-backed tests (excludes `postgres` tag), and runs spotlessCheck
./gradlew spotlessApply  # auto-fixes Java formatting (google-java-format)
./gradlew postgresTest   # runs `postgres`-tagged migration tests against a real PostgreSQL 17 (needs Postgres)
./gradlew bootRun        # http://localhost:8080
```

**Frontend** (from `frontend/`):

```bash
npm run lint            # ESLint
npm run format:check    # Prettier
npm run typecheck       # tsc -b --noEmit
npm test                # Vitest (jsdom suite)
npm run test:layout     # Playwright layout checks — needs test:layout:install once
npm run build           # tsc -b && vite build
```

If the machine does not have a local JDK or Node/npm, run these commands in `eclipse-temurin:21-jdk` or `node:22`
containers mounting the **entire worktree** (not just `backend/`, because tests such as `PlanImportTest` read
`../docs/`) with `--user $(id -u):$(id -g)` so root-owned files are not left behind.

`npm run dev:fixtures` serves the API from `frontend/e2e/apiFixtures.ts` instead of proxying to a backend. If you
add an endpoint or add/change any API field the UI consumes, update `frontend/src/api/*.ts`,
`frontend/e2e/apiFixtures.ts`, and its contract test (`frontend/src/test/apiFixtures.test.ts`), or fixture-backed
runs and layout checks will render broken values or fail.

**Documentation-only changes**: check links and referenced files, and confirm the docs match repository reality.

Additionally, **SonarCloud Code Analysis** reports on pull requests. It comes from the SonarCloud GitHub app, not
from a workflow in this repository, so there is no local command for it. Its quality gate fails when **duplicated
lines in new code exceed 3 %**, which catches copy-pasted blocks in tests and fixtures
(`frontend/e2e/apiFixtures.ts`) just like production code — generate repeated entries with small helpers instead
of duplicating them.

## Required reading order

Before modifying code, read:

1. `docs/architecture-overview.md`
2. `docs/glossary.md`
3. `docs/definition-of-ready.md`
4. `docs/definition-of-done.md`
5. `docs/coding-standards.md`
6. This file's stack and verification sections
7. Relevant ADRs under `docs/adr/` (`ADR-001` .. `ADR-016`)
8. The story spec under `specs/FOR-XXX/` when the work names a key, or when one exists for the area you are changing
9. `.ai/product.md`, `.ai/architecture.md`, `.ai/domain.md`, `.ai/conventions.md`, `.ai/roadmap.md`

For frontend work also read `docs/ui-guidelines.md`; for endpoints, `docs/api-conventions.md`; for running things locally, `docs/local-development.md`.

## How work arrives

**The pull request is the unit of work.** Its description carries the intent, the scope and what was deliberately left out; the commit messages carry the reasoning.

Work up to PR #170 (2026-07-26) was tracked as Jira stories with `FOR-XXX` keys and spec folders under `specs/`. That stopped — keeping Jira in sync cost more than it returned. The 125 spec folders that exist are still worth reading for the areas they cover, because they explain decisions the code alone does not. But **new work gets no Jira key and no spec folder** unless you are asked for one.

So: do not go looking for a Jira story behind a recent change. There isn't one, and its absence is not a gap. Do not scaffold `specs/FOR-XXX/` on your own initiative.

The workflow, whether or not a story exists:

1. Read `AGENTS.md`.
2. If the request names a `FOR-XXX` key, read everything under `specs/FOR-XXX/`.
3. Read the referenced ADRs and the global docs for the area you are touching.
4. Inspect the repository state before changing files — including checking whether what you are about to build already exists.
5. Create a branch (see Branches and pull requests below).
6. Implement only what was asked.
7. Run the checks from the Verification guidance section.
8. Commit and open a PR that explains the reasoning.
9. Stop after the PR unless explicitly asked to continue.

## Branches and pull requests

These are the conventions the repository actually uses. They were read off the merged history, not off an older plan.

**Branch**: `<type>/<kebab-description>`, no Jira key.

```text
feat/entrenamiento-sin-scroll
fix/training-week-scoped-sessions
refactor/design-system-buttons
style/quitar-enlace-estadisticas
chore/dev-api-fixtures
docs/agents-md-al-dia
```

Never work directly on `main`.

**Commits and PR titles**: gitmoji + Conventional Commits, description in Spanish.

```text
✨ feat(training): la semana pasa a ser la página, y cabe entera sin scroll
🐛 fix(compra): la lista de compra se puede crear, y se ve
♻️ refactor(design-system): unificar botones, botones de icono y chips
```

`✨ feat` · `🐛 fix` · `♻️ refactor` · `🧪 test` · `📝 docs` · `🔧 chore` · `🚀 perf` · `💄 style` · `🔒 security` · `🗃️ db`

Never add `Co-Authored-By` or AI attribution trailers.

**PR description**: no template file exists; the sections in use are

```markdown
## What changed

## How it was tested

## Known limitations
```

Add `## Lo que deliberadamente NO se mueve` when scope was deliberately limited — reviewers should not have to guess whether an omission was a decision or an oversight. Include screenshots for UI changes. Link a Jira issue only in the rare case the work came from one.

Prefer squash merge. Keep `main` deployable. Do not merge failing CI unless the failure is unrelated and explicitly documented.

Keep PRs small and reviewable. When a change is unavoidably large, split it into commits that each stand on their own and say in the description which commit carries the decisions.

## Operating rules

- Do not implement code unless the request explicitly asks for implementation.
- Keep changes small, reviewable and tied to one story.
- Preserve hexagonal architecture boundaries.
- Do not place business rules in controllers, UI components or persistence adapters.
- Do not commit secrets, tokens, personal credentials or provider API keys.
- Do not invent requirements when the backlog or spec is silent. Add a note instead.
- Prefer explicit tests over broad unverified changes.
- Update documentation when an architectural decision changes.
- If a story references future functionality that is not present yet, document it as planned instead of creating it early.
- You may read dependency or downstream specs to understand context, but do not implement them unless explicitly requested.

## Architecture principles

- Domain-first design.
- Hexagonal architecture.
- Clear module boundaries.
- Backend owns business rules.
- Frontend consumes read models and commands; it does not duplicate domain logic.
- External providers are adapters, never core domain concepts.

## Quality bar

Every implementation should satisfy:

- Story acceptance criteria.
- Definition of Done.
- Relevant tests/checks from the Verification guidance section.
- No known security regression.
- No hidden coupling between modules.
- Clear error handling.

## Forbidden shortcuts

- Hardcoding user-specific data outside fixtures or seed data.
- Logging sensitive health data or provider tokens.
- Adding wildcard production CORS.
- Bypassing authorization because the MVP is currently single-user.
- Creating speculative abstractions not needed by the current story.
- Claiming a component exists without checking the repository.
- Leaving a comment, message or placeholder that describes a limitation the code no longer has.
- Editing a migration that has already been pushed or applied anywhere. **Every push to a PR branch auto-deploys
  against the real PostgreSQL database via webhook, running Flyway migrations automatically.** Check
  `backend/src/main/resources/db/migration/` for the next free version and verify the migration before the first
  push. If it needs a fix afterwards, add a new migration — editing an already applied file breaks Flyway's
  checksum validation on startup so the app stops booting and no later migration can rescue it (only dropping a
  local development database with `docker compose down -v` recovers locally).
- Working directly in the main checkout used by the deployment webhook. Each deploy switches the checked-out ref
  there; always work in an isolated git worktree.
- A test that deletes whole tables. Every `@SpringBootTest` shares one in-memory database
  (`jdbc:h2:mem:forma`) for the whole JVM, so wiping a table silently breaks any test that reads
  migration-seeded data, and makes the suite depend on alphabetical order. `@DirtiesContext` does not help — a
  fresh context reuses the same named database. Either scope every `DELETE` (and count assertion) by `user_id`
  (or owning key), or give the class its own database with `@TestPropertySource`, as `NutritionPlanServiceTest`
  does.
- Duplicating large data blocks in tests or fixtures (`frontend/e2e/apiFixtures.ts`). SonarCloud fails the PR when
  duplicated lines in new code exceed 3 %; generate repeated entries with helpers instead of copy-pasting them.
- Changing an API field consumed by the UI without updating `frontend/src/api/*.ts`, `frontend/e2e/apiFixtures.ts`,
  and `frontend/src/test/apiFixtures.test.ts` together.
