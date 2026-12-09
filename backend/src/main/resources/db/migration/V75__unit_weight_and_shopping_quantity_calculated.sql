-- =================================================================================================
-- V75 — Peso por unidad en food_catalog, envases conocidos en store_product y marca de cantidad
-- calculada en shopping_list_items (issue #306).
--
-- 1. `food_catalog.unit_weight_grams`: peso aproximado de una unidad/pieza del alimento en gramos
--    (nullable; > 0 cuando consta). Distinto de `food_serving`: cuánto se come en una ración y
--    cuánto pesa una unidad física son hechos diferentes. Se rellena solo lo que consta con certeza
--    (`eggs` = 60 g).
-- 2. `store_product`: rellena `package_amount`/`package_unit` de productos importados de Mercadona
--    antes de PR #301 que traen el formato en `package_size` pero quedaron con cantidad/unidad a
--    NULL, acotado por `id`, `package_size` y `IS NULL` para no pisar ediciones manuales (como V69).
--    También normaliza a mayúsculas cualquier `package_unit` que llegase en minúsculas desde un
--    refresco previo de Mercadona.
-- 3. `shopping_list_items.quantity_calculated`: indica si la cantidad del artículo se pudo calcular
--    a partir de los gramos del plan y del envase/peso por unidad, o si es un 1 provisional que el
--    usuario debe revisar («cantidad sin calcular»).
-- =================================================================================================

ALTER TABLE food_catalog ADD COLUMN unit_weight_grams NUMERIC(6, 1);

ALTER TABLE food_catalog ADD CONSTRAINT chk_food_catalog_unit_weight_grams
    CHECK (unit_weight_grams IS NULL OR unit_weight_grams > 0);

UPDATE food_catalog
   SET unit_weight_grams = 60.0
 WHERE id = 'eggs'
   AND unit_weight_grams IS NULL;

UPDATE store_product
   SET package_amount = 1, package_unit = 'L'
 WHERE id = 'mercadona-4740'
   AND LOWER(TRIM(package_size)) = 'botella 1 l'
   AND package_amount IS NULL
   AND package_unit IS NULL;

UPDATE store_product
   SET package_amount = 0.2, package_unit = 'KG'
 WHERE id = 'mercadona-34865'
   AND LOWER(TRIM(package_size)) = 'paquete 0.2 kg'
   AND package_amount IS NULL
   AND package_unit IS NULL;

UPDATE store_product
   SET package_amount = 0.45, package_unit = 'KG'
 WHERE id = 'mercadona-69239'
   AND LOWER(TRIM(package_size)) = 'pieza 0.45 kg'
   AND package_amount IS NULL
   AND package_unit IS NULL;

UPDATE store_product
   SET package_amount = 0.17, package_unit = 'KG'
 WHERE id = 'mercadona-3819'
   AND LOWER(TRIM(package_size)) = 'pieza 0.17 kg'
   AND package_amount IS NULL
   AND package_unit IS NULL;

UPDATE store_product
   SET package_unit = UPPER(TRIM(package_unit))
 WHERE package_unit IS NOT NULL
   AND package_unit <> UPPER(TRIM(package_unit));

ALTER TABLE shopping_list_items
    ADD COLUMN quantity_calculated BOOLEAN NOT NULL DEFAULT TRUE;
