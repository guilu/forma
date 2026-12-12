-- =================================================================================================
-- V80 — Origen del consumo descontado en pantry_item (issue #325).
--
-- Al cerrar una semana (#325), el consumo descontado de lo comprado sale del diario en los días con
-- registros y del plan en los días sin registros. Guardar `consumption_source` en `pantry_item`
-- permite a la pantalla de Compra mostrar en la despensa si cada existencia automática se calculó
-- «según tu diario» (`DIARY`), «según el plan» (`PLAN`) o combinando ambos (`MIXED`).
--
-- Las filas `AUTO` previas a esta migración se calcularon únicamente con el plan, por lo que se
-- rellenan con `PLAN`. Las filas `MANUAL` no proceden de descontar consumo y quedan a `NULL`.
-- =================================================================================================

ALTER TABLE pantry_item ADD COLUMN consumption_source VARCHAR(16);

UPDATE pantry_item
   SET consumption_source = 'PLAN'
 WHERE source = 'AUTO'
   AND consumption_source IS NULL;

ALTER TABLE pantry_item ADD CONSTRAINT chk_pantry_item_consumption_source
    CHECK (consumption_source IS NULL OR consumption_source IN ('DIARY', 'PLAN', 'MIXED'));

ALTER TABLE pantry_item ADD CONSTRAINT chk_pantry_item_manual_consumption_source
    CHECK (source <> 'MANUAL' OR consumption_source IS NULL);
