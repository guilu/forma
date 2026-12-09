-- =================================================================================================
-- V76 — Despensa por usuario y alimento, duración/caducidad en food_catalog y descuento por
-- despensa en shopping_list_items (issue #307).
--
-- 1. `food_catalog.shelf_life_days` + `food_catalog.non_perishable`:
--    Modela explícitamente los tres estados sin usar 0 como valor mágico (FOR-134):
--      * non_perishable = FALSE, shelf_life_days IS NULL -> «no se sabe» (conservador: NO arrastra)
--      * non_perishable = TRUE,  shelf_life_days IS NULL -> «no caduca» (arrastra sin caducidad)
--      * non_perishable = FALSE, shelf_life_days > 0     -> «caduca en N días»
--    Se rellenan únicamente los 23 alimentos presentes en el plan activo sembrado (V56) con valores
--    conservadores; el resto del catálogo queda sin definir para no arrastrar perecederos por error.
-- 2. `pantry_item`:
--    Existencias en gramos por usuario y alimento (`UNIQUE (user_id, food_id)`), con fecha de
--    entrada (`added_on`), caducidad calculada (`expires_on`, nula si no caduca o sin definir) y
--    origen (`AUTO` del sobrante al cerrar semana o `MANUAL` por corrección del usuario).
-- 3. `shopping_list_items.food_id` y `shopping_list_items.pantry_deducted_grams`:
--    Registra el alimento del plan y los gramos descontados de la despensa en el momento de generar
--    la lista; `quantity = 0` representa un artículo cubierto íntegramente por la despensa que
--    conserva sus usos (#304) y su coste de consumo semanal.
-- =================================================================================================

ALTER TABLE food_catalog ADD COLUMN shelf_life_days INTEGER;
ALTER TABLE food_catalog ADD COLUMN non_perishable BOOLEAN NOT NULL DEFAULT FALSE;

ALTER TABLE food_catalog ADD CONSTRAINT chk_food_catalog_shelf_life_days
    CHECK (shelf_life_days IS NULL OR shelf_life_days > 0);
ALTER TABLE food_catalog ADD CONSTRAINT chk_food_catalog_shelf_life_exclusive
    CHECK (NOT (non_perishable AND shelf_life_days IS NOT NULL));

-- Alimentos del plan activo sembrado (V56): no caducan (secos, aceite, suplementos, conservas,
-- congelados). Acotado por estado sin definir para no pisar ediciones manuales.
UPDATE food_catalog
   SET non_perishable = TRUE
 WHERE id IN (
     'oats',
     'whey-protein',
     'rice',
     'whole-wheat-pasta',
     'olive-oil',
     'almonds-walnuts',
     'tuna',
     'berries'
 )
   AND shelf_life_days IS NULL
   AND non_perishable = FALSE;

-- Alimentos perecederos del plan activo sembrado (V56): duraciones conservadoras en días.
UPDATE food_catalog SET shelf_life_days = 2  WHERE id IN ('fish', 'salmon') AND shelf_life_days IS NULL AND non_perishable = FALSE;
UPDATE food_catalog SET shelf_life_days = 3  WHERE id = 'chicken' AND shelf_life_days IS NULL AND non_perishable = FALSE;
UPDATE food_catalog SET shelf_life_days = 4  WHERE id = 'turkey' AND shelf_life_days IS NULL AND non_perishable = FALSE;
UPDATE food_catalog SET shelf_life_days = 5  WHERE id IN ('salad', 'vegetables', 'banana', 'whole-wheat-bread') AND shelf_life_days IS NULL AND non_perishable = FALSE;
UPDATE food_catalog SET shelf_life_days = 10 WHERE id IN ('fresh-cheese', 'egg-whites') AND shelf_life_days IS NULL AND non_perishable = FALSE;
UPDATE food_catalog SET shelf_life_days = 14 WHERE id IN ('skim-milk', 'yogurt', 'sweet-potato') AND shelf_life_days IS NULL AND non_perishable = FALSE;
UPDATE food_catalog SET shelf_life_days = 21 WHERE id IN ('eggs', 'potato') AND shelf_life_days IS NULL AND non_perishable = FALSE;

CREATE TABLE pantry_item (
    id          UUID                     PRIMARY KEY,
    user_id     UUID                     NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    food_id     VARCHAR(64)              NOT NULL REFERENCES food_catalog (id) ON DELETE CASCADE,
    grams       NUMERIC(8, 1)            NOT NULL,
    added_on    DATE                     NOT NULL,
    expires_on  DATE,
    source      VARCHAR(16)              NOT NULL,
    updated_at  TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_pantry_item_user_food  UNIQUE (user_id, food_id),
    CONSTRAINT chk_pantry_item_grams     CHECK (grams > 0),
    CONSTRAINT chk_pantry_item_source    CHECK (source IN ('AUTO', 'MANUAL')),
    CONSTRAINT chk_pantry_item_dates     CHECK (expires_on IS NULL OR expires_on >= added_on)
);

CREATE INDEX idx_pantry_item_user ON pantry_item (user_id);

ALTER TABLE shopping_list_items ADD COLUMN food_id VARCHAR(64);
ALTER TABLE shopping_list_items ADD COLUMN pantry_deducted_grams NUMERIC(8, 1) NOT NULL DEFAULT 0;

ALTER TABLE shopping_list_items ADD CONSTRAINT fk_shopping_list_items_food
    FOREIGN KEY (food_id) REFERENCES food_catalog (id) ON DELETE SET NULL;
ALTER TABLE shopping_list_items ADD CONSTRAINT chk_shopping_list_items_pantry_deducted
    CHECK (pantry_deducted_grams >= 0);
ALTER TABLE shopping_list_items ADD CONSTRAINT chk_shopping_list_items_quantity
    CHECK (quantity >= 0);
