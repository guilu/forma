-- Shopping: persist plan meals and unresolved lines not covered by the shopping list (issue #305).
--
-- Stored at generation time alongside shopping_lists (rather than recomputed on read) so the
-- notice matches the exact list that was generated; when the active plan later changes,
-- shopping_lists' stale detection (#303) already signals that regeneration is needed.
--
-- Child of shopping_lists with ON DELETE CASCADE so deleting the list automatically cleans up its
-- uncovered entries. Catalog-fallback lists (source = 'CATALOG') have no rows here.
-- Uncovered entries are never shopping items, never carry a price, and never contribute to budget.
CREATE TABLE shopping_list_uncovered (
    id               UUID         PRIMARY KEY,
    shopping_list_id UUID         NOT NULL REFERENCES shopping_lists (id) ON DELETE CASCADE,
    day_of_week      INTEGER      NOT NULL,
    meal_type        VARCHAR(32)  NOT NULL,
    meal_name        VARCHAR(200) NOT NULL,
    reason           VARCHAR(32)  NOT NULL,
    detail           TEXT         NOT NULL,
    sort_order       INTEGER      NOT NULL DEFAULT 0,
    CONSTRAINT chk_shopping_list_uncovered_day        CHECK (day_of_week BETWEEN 1 AND 7),
    CONSTRAINT chk_shopping_list_uncovered_reason     CHECK (
        reason IN ('INSTRUCTIONS_ONLY', 'INSTRUCTIONS_WITH_ITEMS', 'UNRESOLVED')
    ),
    CONSTRAINT chk_shopping_list_uncovered_sort_order CHECK (sort_order >= 0)
);

CREATE INDEX idx_shopping_list_uncovered_list
    ON shopping_list_uncovered (shopping_list_id, sort_order);
