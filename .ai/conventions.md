# FORMA AI Conventions

## Naming

Use names from `docs/glossary.md`.

## Work tracking and branches

- Pull requests (and GitHub issues, when present) are the unit of work; Jira tracking (`FOR-XXX`) stopped after PR #170.
- Do not scaffold `specs/FOR-XXX/` folders for new work unless explicitly requested; existing folders remain useful context.
- Branches follow `<type>/<kebab-description>` with no Jira key (see `AGENTS.md`).

## Backend

- Keep controllers thin.
- Keep use cases explicit.
- Keep adapters replaceable.
- Do not expose persistence entities as API responses.

## Frontend

- Use shared components for common UI patterns.
- Do not duplicate domain calculations.
- Handle loading, empty and error states.

## Tests

- Add tests where behavior changes.
- Keep tests at the lowest practical layer.
- Use fixtures deliberately.

## Documentation

- Update ADRs for architecture changes.
- Update glossary when introducing domain terms.
- Update existing specs when implementation clarifies behavior (do not create new `specs/FOR-XXX/` folders unless asked).
