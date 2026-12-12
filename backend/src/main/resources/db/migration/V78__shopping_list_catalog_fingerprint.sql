-- Shopping: persist a fingerprint of the plan + catalog inputs used to generate a list (issue #322).
--
-- Editing a recipe, food serving, food unit weight / shelf life, or store product package changes
-- what a plan-backed shopping list should ask for without moving nutrition_plan.updated_at.
-- Storing a deterministic SHA-256 hex digest (64 chars) of the resolved plan demand and chosen
-- products/packages lets currentView() recompute and compare on read.
--
-- Pre-existing lists (and CATALOG fallback lists) keep catalog_fingerprint NULL and are not
-- marked stale solely for lacking one.

ALTER TABLE shopping_lists ADD COLUMN catalog_fingerprint VARCHAR(64);

ALTER TABLE shopping_lists ADD CONSTRAINT chk_shopping_lists_catalog_fingerprint CHECK (
  source = 'PLAN' OR catalog_fingerprint IS NULL
);
