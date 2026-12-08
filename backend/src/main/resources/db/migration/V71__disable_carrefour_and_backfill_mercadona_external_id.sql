-- Retire Carrefour (no API/sync adapter exists) and backfill missing Mercadona external_id
-- on seeded V40 rows whose name or url was edited before or after V40 ran.

UPDATE store SET enabled = FALSE WHERE id = 'CARREFOUR';

UPDATE store_product SET external_id = '86341' WHERE id = 'mercadona-oats' AND external_id IS NULL;
UPDATE store_product SET external_id = '3819' WHERE id = 'mercadona-banana' AND external_id IS NULL;
UPDATE store_product SET external_id = '31504' WHERE id = 'mercadona-eggs' AND external_id IS NULL;
UPDATE store_product SET external_id = '31312' WHERE id = 'mercadona-egg-whites' AND external_id IS NULL;
UPDATE store_product SET external_id = '51071' WHERE id = 'mercadona-fresh-cheese' AND external_id IS NULL;
UPDATE store_product SET external_id = '21256' WHERE id = 'mercadona-yogurt' AND external_id IS NULL;
UPDATE store_product SET external_id = '3724' WHERE id = 'mercadona-chicken' AND external_id IS NULL;
UPDATE store_product SET external_id = '5710' WHERE id = 'mercadona-turkey' AND external_id IS NULL;
UPDATE store_product SET external_id = '18018' WHERE id = 'mercadona-tuna' AND external_id IS NULL;
UPDATE store_product SET external_id = '82610.1' WHERE id = 'mercadona-fish' AND external_id IS NULL;
UPDATE store_product SET external_id = '87204' WHERE id = 'mercadona-salmon' AND external_id IS NULL;
UPDATE store_product SET external_id = '5044' WHERE id = 'mercadona-rice' AND external_id IS NULL;
UPDATE store_product SET external_id = '35778' WHERE id = 'mercadona-whole-wheat-pasta' AND external_id IS NULL;
UPDATE store_product SET external_id = '69099' WHERE id = 'mercadona-potato' AND external_id IS NULL;
UPDATE store_product SET external_id = '12049.1' WHERE id = 'mercadona-whole-wheat-bread' AND external_id IS NULL;
UPDATE store_product SET external_id = '52534' WHERE id = 'mercadona-vegetables' AND external_id IS NULL;
UPDATE store_product SET external_id = '69706' WHERE id = 'mercadona-salad' AND external_id IS NULL;
UPDATE store_product SET external_id = '4740' WHERE id = 'mercadona-olive-oil' AND external_id IS NULL;
UPDATE store_product SET external_id = '86809' WHERE id = 'mercadona-almonds-walnuts' AND external_id IS NULL;
UPDATE store_product SET external_id = '61089' WHERE id = 'mercadona-berries' AND external_id IS NULL;
UPDATE store_product SET external_id = '10384' WHERE id = 'mercadona-skim-milk' AND external_id IS NULL;
