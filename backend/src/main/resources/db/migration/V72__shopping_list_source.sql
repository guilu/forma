-- Shopping: persist where a shopping list came from (issue #303).
--
-- A shopping list is generated either from the caller's active nutrition plan ('PLAN', with
-- source_plan_id pointing at that plan) or from the full store catalog ('CATALOG', fallback when
-- no active plan covers the current week). Recording this on shopping_lists lets the UI state
-- truthfully where the list came from and detect when the active plan changed or was edited after
-- generated_at.
--
-- Pre-existing lists predate this tracking, so they default to 'CATALOG' with source_plan_id NULL.
--
-- ON DELETE SET NULL on source_plan_id (like V55's meal_log_entry.nutrition_plan_meal_id): deleting
-- a nutrition plan must not fail with a foreign-key violation or wipe the user's shopping list; it
-- simply clears the pointer while keeping source = 'PLAN', which makes the list stale and prompts
-- the user to regenerate. Because ON DELETE SET NULL can clear source_plan_id on a 'PLAN' row, the
-- check constraint allows (source = 'PLAN' AND source_plan_id IS NULL) while still forbidding a
-- 'CATALOG' row from pointing at a plan.

ALTER TABLE shopping_lists ADD COLUMN source VARCHAR(16) NOT NULL DEFAULT 'CATALOG';

ALTER TABLE shopping_lists ADD COLUMN source_plan_id UUID;

ALTER TABLE shopping_lists ADD CONSTRAINT chk_shopping_lists_source CHECK (
  source IN ('PLAN', 'CATALOG')
);

ALTER TABLE shopping_lists ADD CONSTRAINT chk_shopping_lists_source_plan CHECK (
  source = 'PLAN' OR source_plan_id IS NULL
);

ALTER TABLE shopping_lists
  ADD CONSTRAINT fk_shopping_lists_source_plan
  FOREIGN KEY (source_plan_id) REFERENCES nutrition_plan (id) ON DELETE SET NULL;
