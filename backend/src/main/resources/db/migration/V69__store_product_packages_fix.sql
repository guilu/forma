-- =================================================================================================
-- V69 — Corregir y completar los tamaños de envase en store_product (V40 vs V59).
--
-- V40 actualizó 21 productos de Mercadona con su formato real («Caja 0.8 kg», «Bandeja 0.5 kg»,
-- «Tarrina 0.5 kg», etc.), pero V59 se escribió mirando V36: dejó 14 envases a NULL y puso 500 g
-- a la avena cuando V40 ya la había cambiado a «Caja 0.8 kg».
--
-- Cada UPDATE está acotado por los valores previos esperados para no pisar ediciones manuales ni
-- productos refrescados por un administrador.
-- =================================================================================================

UPDATE store_product
   SET package_amount = 0.8, package_unit = 'KG'
 WHERE id = 'mercadona-oats'
   AND package_size = 'Caja 0.8 kg'
   AND package_amount = 500
   AND package_unit = 'G';

UPDATE store_product
   SET package_amount = 0.17, package_unit = 'KG'
 WHERE id = 'mercadona-banana'
   AND package_size = 'Pieza 0.17 kg'
   AND package_amount IS NULL;

UPDATE store_product
   SET package_amount = 1, package_unit = 'L'
 WHERE id = 'mercadona-egg-whites'
   AND package_size = 'Botella 1 l'
   AND package_amount IS NULL;

UPDATE store_product
   SET package_amount = 0.5, package_unit = 'KG'
 WHERE id = 'mercadona-fresh-cheese'
   AND package_size = 'Tarrina 0.5 kg'
   AND package_amount IS NULL;

UPDATE store_product
   SET package_amount = 0.5, package_unit = 'KG'
 WHERE id = 'mercadona-yogurt'
   AND package_size = 'Bote 0.5 kg'
   AND package_amount IS NULL;

UPDATE store_product
   SET package_amount = 0.5, package_unit = 'KG'
 WHERE id = 'mercadona-chicken'
   AND package_size = 'Bandeja 0.5 kg'
   AND package_amount IS NULL;

UPDATE store_product
   SET package_amount = 0.2, package_unit = 'KG'
 WHERE id = 'mercadona-turkey'
   AND package_size = 'Paquete 0.2 kg'
   AND package_amount IS NULL;

UPDATE store_product
   SET package_amount = 0.48, package_unit = 'KG'
 WHERE id = 'mercadona-tuna'
   AND package_size = '0.48 kg'
   AND package_amount IS NULL;

UPDATE store_product
   SET package_amount = 1.12, package_unit = 'KG'
 WHERE id = 'mercadona-fish'
   AND package_size = 'Pieza 1.12 kg'
   AND package_amount IS NULL;

UPDATE store_product
   SET package_amount = 0.35, package_unit = 'KG'
 WHERE id = 'mercadona-salmon'
   AND package_size = 'Bandeja 0.35 kg'
   AND package_amount IS NULL;

UPDATE store_product
   SET package_amount = 0.35, package_unit = 'KG'
 WHERE id = 'mercadona-whole-wheat-bread'
   AND package_size = '0.35 kg'
   AND package_amount IS NULL;

UPDATE store_product
   SET package_amount = 1, package_unit = 'KG'
 WHERE id = 'mercadona-vegetables'
   AND package_size = 'Paquete 1 kg'
   AND package_amount IS NULL;

UPDATE store_product
   SET package_amount = 0.25, package_unit = 'KG'
 WHERE id = 'mercadona-salad'
   AND package_size = 'Paquete 0.25 kg'
   AND package_amount IS NULL;

UPDATE store_product
   SET package_amount = 0.3, package_unit = 'KG'
 WHERE id = 'mercadona-berries'
   AND package_size = 'Paquete 0.3 kg'
   AND package_amount IS NULL;
