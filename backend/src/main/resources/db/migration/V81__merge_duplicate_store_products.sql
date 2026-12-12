-- V81 — Fusionar productos de tienda duplicados (issue #338).
--
-- Un `store_product` tecleado a mano (sin `external_id`) que apunta al mismo producto de la tienda
-- que otro importado (con `external_id`) es un duplicado del importado. El tecleado nunca se
-- refresca (#318 solo refresca filas con origen en tienda), así que su precio se queda viejo y aun
-- así puede ganar en la lista. Esta migración funde cada duplicado en su importado.
--
-- Qué es «el mismo producto de la tienda» (misma `store` en ambos casos):
--   * la misma `url` (sin espacios alrededor), o
--   * en Mercadona, el id de producto que se deduce de la url (`/product/<id>`) es el
--     `external_id` del importado. Es la misma regla con la que `StoreProductService` rellena
--     `external_id` al editar y con la que rechaza duplicados nuevos.
-- Si varios importados encajan, gana el de menor id, para que el resultado sea determinista.
--
-- Genérica: no nombra ningún id. Sin duplicados, no cambia nada.
--
-- Referencias que se mueven, por cada duplicado:
--   1. `store_product.food_id`/`notes` del importado: si el importado no tiene, hereda los del
--      duplicado. Sin `food_id` el importado no cubriría el alimento y la lista lo perdería.
--   2. `shopping_products` (FK, única por usuario y producto). Por cada usuario queda una sola fila
--      «superviviente» para el importado: la que ya tenía para él o, si no tenía ninguna, la de
--      menor id entre las suyas que apuntaban a duplicados. La superviviente conserva sus propios
--      valores (incluidos sus precios y nombres sobrescritos) y solo hereda de las que se borran:
--        - `linked_food_item_id`, si la superviviente no tiene;
--        - `notes`, añadidas al final si son distintas, para no perder nada que el usuario escribió.
--      NO hereda precio, nombre, envase ni url sobrescritos de las que se borran: describían otra
--      fila del catálogo y traerlos congelaría justo el precio que esta migración quiere dejar atrás.
--   3. `shopping_list_items.product_id` (referencia blanda, sin FK): apunta o bien a un
--      `shopping_products.id` o bien directamente a un `store_product.id`. Las que apuntaban a una
--      fila de `shopping_products` borrada pasan a la superviviente; las que apuntaban al duplicado
--      pasan al importado.
--   4. La huella de catálogo de #322 (`shopping_lists.catalog_fingerprint`) es un hash y no se
--      reescribe: una lista generada con el duplicado deja de coincidir y se marca con desfase, que
--      es justo el aviso que hace falta para regenerarla con el precio sincronizado.
-- Por último se borra el duplicado.
--
-- Portable a H2 (MODE=PostgreSQL, tests) y PostgreSQL 17. Las tablas de trabajo son normales (no
-- TEMPORARY) por portabilidad, y se borran al final.

CREATE TABLE store_product_merge (
    duplicate_id VARCHAR(64) PRIMARY KEY,
    kept_id      VARCHAR(64)
);

INSERT INTO store_product_merge (duplicate_id, kept_id)
SELECT dup.id,
       (SELECT imp.id
          FROM store_product imp
         WHERE imp.store = dup.store
           AND imp.external_id IS NOT NULL
           AND (TRIM(imp.url) = TRIM(dup.url)
                OR (dup.store = 'MERCADONA'
                    AND imp.external_id = REGEXP_SUBSTR(
                          TRIM(dup.url),
                          '^https?://tienda\.mercadona\.es/product/([0-9]+(?:\.[0-9]+)?)',
                          1, 1, 'c', 1)))
         ORDER BY imp.id
         LIMIT 1)
  FROM store_product dup
 WHERE dup.external_id IS NULL
   AND dup.url IS NOT NULL
   AND TRIM(dup.url) <> '';

DELETE FROM store_product_merge WHERE kept_id IS NULL;

-- 1. El importado hereda el alimento y las notas si no los tiene.
UPDATE store_product kept
   SET food_id = COALESCE(kept.food_id,
         (SELECT dup.food_id
            FROM store_product dup
            JOIN store_product_merge m ON m.duplicate_id = dup.id
           WHERE m.kept_id = kept.id AND dup.food_id IS NOT NULL
           ORDER BY dup.id
           LIMIT 1)),
       notes = COALESCE(NULLIF(TRIM(kept.notes), ''),
         (SELECT dup.notes
            FROM store_product dup
            JOIN store_product_merge m ON m.duplicate_id = dup.id
           WHERE m.kept_id = kept.id AND NULLIF(TRIM(dup.notes), '') IS NOT NULL
           ORDER BY dup.id
           LIMIT 1))
 WHERE kept.id IN (SELECT kept_id FROM store_product_merge);

-- 2. shopping_products: una superviviente por usuario e importado.
CREATE TABLE shopping_product_merge (
    old_id      UUID PRIMARY KEY,
    user_id     UUID        NOT NULL,
    kept_id     VARCHAR(64) NOT NULL,
    survivor_id UUID
);

INSERT INTO shopping_product_merge (old_id, user_id, kept_id)
SELECT sp.id, sp.user_id, m.kept_id
  FROM shopping_products sp
  JOIN store_product_merge m ON m.duplicate_id = sp.store_product_id;

UPDATE shopping_product_merge spm
   SET survivor_id = COALESCE(
         (SELECT sp.id
            FROM shopping_products sp
           WHERE sp.user_id = spm.user_id AND sp.store_product_id = spm.kept_id),
         (SELECT other.old_id
            FROM shopping_product_merge other
           WHERE other.user_id = spm.user_id AND other.kept_id = spm.kept_id
           ORDER BY CAST(other.old_id AS VARCHAR(36))
           LIMIT 1));

UPDATE shopping_products s
   SET linked_food_item_id = COALESCE(s.linked_food_item_id,
         (SELECT lost.linked_food_item_id
            FROM shopping_products lost
            JOIN shopping_product_merge m ON m.old_id = lost.id
           WHERE m.survivor_id = s.id AND m.old_id <> s.id
             AND lost.linked_food_item_id IS NOT NULL
           ORDER BY CAST(lost.id AS VARCHAR(36))
           LIMIT 1))
 WHERE s.id IN (SELECT survivor_id FROM shopping_product_merge WHERE old_id <> survivor_id);

-- Notas: las de las filas que se borran se añaden al final, en orden de id, salvo las que la
-- superviviente ya contiene.
CREATE TABLE shopping_product_merge_notes (
    survivor_id UUID PRIMARY KEY,
    notes       TEXT NOT NULL
);

INSERT INTO shopping_product_merge_notes (survivor_id, notes)
SELECT m.survivor_id,
       STRING_AGG(TRIM(lost.notes), CHR(10) ORDER BY CAST(lost.id AS VARCHAR(36)))
  FROM shopping_product_merge m
  JOIN shopping_products lost ON lost.id = m.old_id
  JOIN shopping_products survivor ON survivor.id = m.survivor_id
 WHERE m.old_id <> m.survivor_id
   AND NULLIF(TRIM(lost.notes), '') IS NOT NULL
   AND (survivor.notes IS NULL OR POSITION(TRIM(lost.notes) IN survivor.notes) = 0)
 GROUP BY m.survivor_id;

UPDATE shopping_products s
   SET notes = (SELECT CASE
                         WHEN NULLIF(TRIM(s.notes), '') IS NULL THEN n.notes
                         ELSE s.notes || CHR(10) || n.notes
                       END
                  FROM shopping_product_merge_notes n
                 WHERE n.survivor_id = s.id)
 WHERE s.id IN (SELECT survivor_id FROM shopping_product_merge_notes);

-- 3a. Artículos de lista que apuntaban a una fila de shopping_products que se va a borrar.
UPDATE shopping_list_items
   SET product_id = (SELECT CAST(m.survivor_id AS VARCHAR(36))
                       FROM shopping_product_merge m
                      WHERE CAST(m.old_id AS VARCHAR(36)) = shopping_list_items.product_id)
 WHERE product_id IN (SELECT CAST(old_id AS VARCHAR(36))
                        FROM shopping_product_merge
                       WHERE old_id <> survivor_id);

DELETE FROM shopping_products
 WHERE id IN (SELECT old_id FROM shopping_product_merge WHERE old_id <> survivor_id);

-- Solo queda, por usuario, una fila que apunte a duplicados de cada importado, y ninguna si ya
-- tenía una para el importado: repuntar no puede chocar con uq_shopping_products_user_store_product.
UPDATE shopping_products
   SET store_product_id = (SELECT m.kept_id
                             FROM store_product_merge m
                            WHERE m.duplicate_id = shopping_products.store_product_id)
 WHERE store_product_id IN (SELECT duplicate_id FROM store_product_merge);

-- 3b. Artículos de lista que apuntaban directamente al duplicado.
UPDATE shopping_list_items
   SET product_id = (SELECT m.kept_id
                       FROM store_product_merge m
                      WHERE m.duplicate_id = shopping_list_items.product_id)
 WHERE product_id IN (SELECT duplicate_id FROM store_product_merge);

-- Por último, el duplicado.
DELETE FROM store_product WHERE id IN (SELECT duplicate_id FROM store_product_merge);

DROP TABLE shopping_product_merge_notes;
DROP TABLE shopping_product_merge;
DROP TABLE store_product_merge;
