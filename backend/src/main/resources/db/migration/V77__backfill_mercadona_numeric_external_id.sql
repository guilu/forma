-- Backfill external_id for manually created Mercadona rows whose id already embeds the shop's
-- numeric product id (`mercadona-<number>`), provided external_id is NULL and no other row in the
-- same store already owns that external_id (unique constraint uq_store_product_store_external).
--
-- Leaves duplicate rows (such as `mercadona-3819`, which collides with `mercadona-banana`'s
-- external_id = '3819') and non-numeric/other-store rows (such as `mercadona-whey-protein`)
-- untouched so existing shopping lists keep working cleanly (issue #330).

UPDATE store_product target
SET external_id = SUBSTRING(target.id FROM 11)
WHERE target.store = 'MERCADONA'
  AND target.external_id IS NULL
  AND REGEXP_LIKE(target.id, '^mercadona-[0-9]+$')
  AND NOT EXISTS (
    SELECT 1
    FROM store_product other
    WHERE other.store = target.store
      AND other.external_id = SUBSTRING(target.id FROM 11)
  );
