-- =================================================================================================
-- V79 — Artículos manuales en shopping_list_items (issue #324).
--
-- 1. `shopping_list_items.origin`: distingue artículos generados desde el plan/catálogo (`PLAN`)
--    de artículos añadidos a mano por el usuario (`MANUAL`). Los artículos existentes reciben
--    `PLAN` por defecto.
-- 2. `shopping_list_items.product_id`: pasa a admitir NULL para artículos manuales de texto libre
--    sin producto en catálogo ni alimento asociado.
-- 3. `shopping_list_items.custom_name`: nombre libre para artículos manuales de texto libre
--    (máximo 200 caracteres; NULL para artículos de plan o manuales respaldados por producto/alimento).
-- 4. `shopping_list_items.uncovered_text`: texto de la comida no cubierta (#305) que el usuario
--    cubrió a mano mediante el atajo «Añadir a la lista», para reflejar «añadido a mano» incluso
--    tras recargar o regenerar dentro de la misma semana.
-- =================================================================================================

ALTER TABLE shopping_list_items ALTER COLUMN product_id DROP NOT NULL;

ALTER TABLE shopping_list_items ADD COLUMN origin VARCHAR(16) NOT NULL DEFAULT 'PLAN';
ALTER TABLE shopping_list_items ADD COLUMN custom_name VARCHAR(200);
ALTER TABLE shopping_list_items ADD COLUMN uncovered_text TEXT;

ALTER TABLE shopping_list_items ADD CONSTRAINT chk_shopping_list_items_origin
    CHECK (origin IN ('PLAN', 'MANUAL'));

ALTER TABLE shopping_list_items ADD CONSTRAINT chk_shopping_list_items_identity
    CHECK (
        (origin = 'PLAN' AND product_id IS NOT NULL AND custom_name IS NULL AND uncovered_text IS NULL)
        OR (
            origin = 'MANUAL'
            AND (
                (product_id IS NOT NULL AND custom_name IS NULL)
                OR (product_id IS NULL AND custom_name IS NOT NULL AND TRIM(custom_name) <> '')
            )
        )
    );

ALTER TABLE shopping_list_items ADD CONSTRAINT chk_shopping_list_items_manual_quantity
    CHECK (origin = 'PLAN' OR quantity >= 1);
