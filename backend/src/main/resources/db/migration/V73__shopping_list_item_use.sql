-- Shopping: persist where each plan-generated shopping list item is used during the week (issue #304).
--
-- Stored at generation time alongside shopping_list_items (rather than recomputed on read) so the
-- uses always match the exact quantities and packages generated for that list; when the active
-- plan later changes, shopping_lists' stale detection (#303) already signals that regeneration is
-- needed.
--
-- Child of shopping_list_items with ON DELETE CASCADE so regenerating the list or deleting a single
-- item automatically cleans up its uses. Catalog-fallback and manually-added items simply have no
-- rows here (never fabricated).
CREATE TABLE shopping_list_item_use (
    id                    UUID          PRIMARY KEY,
    shopping_list_item_id UUID          NOT NULL REFERENCES shopping_list_items (id) ON DELETE CASCADE,
    day_of_week           INTEGER       NOT NULL,
    meal_type             VARCHAR(32)   NOT NULL,
    meal_name             VARCHAR(200)  NOT NULL,
    dish_name             VARCHAR(200),
    grams                 NUMERIC(8, 1) NOT NULL,
    sort_order            INTEGER       NOT NULL DEFAULT 0,
    CONSTRAINT chk_shopping_list_item_use_day        CHECK (day_of_week BETWEEN 1 AND 7),
    CONSTRAINT chk_shopping_list_item_use_grams      CHECK (grams > 0),
    CONSTRAINT chk_shopping_list_item_use_sort_order CHECK (sort_order >= 0)
);

CREATE INDEX idx_shopping_list_item_use_item
    ON shopping_list_item_use (shopping_list_item_id, sort_order);
