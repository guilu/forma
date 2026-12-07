-- Seed unambiguous food preparation states, starter recipes, and core food equivalences.

UPDATE food_catalog SET preparation = 'CRUDO' WHERE id IN ('rice', 'whole-wheat-pasta', 'oats') AND preparation IS NULL;
UPDATE food_catalog SET preparation = 'TAL_CUAL' WHERE id IN (
  'olive-oil',
  'skim-milk',
  'yogurt',
  'fresh-cheese',
  'banana',
  'berries',
  'almonds-walnuts',
  'whole-wheat-bread',
  'whey-protein'
) AND preparation IS NULL;

INSERT INTO recipe (id, name, servings, notes, enabled)
VALUES
  ('bol-avena-proteina', 'Bol de avena y proteína', 1, 'Mezclar la avena con leche y proteína; añadir frutos rojos.', TRUE),
  ('pollo-arroz-verduras', 'Pollo con arroz y verduras', 1, 'Pechuga a la plancha con arroz cocido y verduras salteadas.', TRUE),
  ('merluza-patata-ensalada', 'Merluza con patata y ensalada', 1, 'Merluza y patata al vapor o cocida con ensalada verde.', TRUE),
  ('tortilla-claras-tostada', 'Tortilla de claras y pan integral', 1, 'Tortilla de claras con un huevo entero acompañada de pan integral.', TRUE);

INSERT INTO recipe_ingredient (recipe_id, food_id, grams, sort_order)
VALUES
  ('bol-avena-proteina', 'oats', 60.0, 0),
  ('bol-avena-proteina', 'skim-milk', 200.0, 1),
  ('bol-avena-proteina', 'whey-protein', 30.0, 2),
  ('bol-avena-proteina', 'berries', 80.0, 3),

  ('pollo-arroz-verduras', 'chicken', 180.0, 0),
  ('pollo-arroz-verduras', 'rice', 80.0, 1),
  ('pollo-arroz-verduras', 'vegetables', 200.0, 2),
  ('pollo-arroz-verduras', 'olive-oil', 10.0, 3),

  ('merluza-patata-ensalada', 'fish', 200.0, 0),
  ('merluza-patata-ensalada', 'potato', 250.0, 1),
  ('merluza-patata-ensalada', 'salad', 150.0, 2),
  ('merluza-patata-ensalada', 'olive-oil', 10.0, 3),

  ('tortilla-claras-tostada', 'egg-whites', 200.0, 0),
  ('tortilla-claras-tostada', 'eggs', 60.0, 1),
  ('tortilla-claras-tostada', 'whole-wheat-bread', 60.0, 2),
  ('tortilla-claras-tostada', 'olive-oil', 5.0, 3);

INSERT INTO food_equivalence (id, source_food_id, target_food_id, basis, source_reference_g, max_macro_deviation_pct, notes, enabled)
VALUES
  ('10000000-0000-0000-0000-000000000001', 'rice', 'whole-wheat-pasta', 'CARBS', 100.0, 20.0, 'Equivalencia en seco por carbohidratos', TRUE),
  ('10000000-0000-0000-0000-000000000002', 'whole-wheat-pasta', 'rice', 'CARBS', 100.0, 20.0, 'Equivalencia en seco por carbohidratos', TRUE),
  ('10000000-0000-0000-0000-000000000004', 'potato', 'sweet-potato', 'CARBS', 100.0, 15.0, 'Tubérculos equivalentes por carbohidratos', TRUE),
  ('10000000-0000-0000-0000-000000000005', 'sweet-potato', 'potato', 'CARBS', 100.0, 15.0, 'Tubérculos equivalentes por carbohidratos', TRUE),
  ('10000000-0000-0000-0000-000000000006', 'chicken', 'turkey', 'PROTEIN', 100.0, 10.0, 'Aves magras equivalentes por proteína', TRUE),
  ('10000000-0000-0000-0000-000000000007', 'turkey', 'chicken', 'PROTEIN', 100.0, 10.0, 'Aves magras equivalentes por proteína', TRUE),
  ('10000000-0000-0000-0000-000000000008', 'chicken', 'fish', 'PROTEIN', 100.0, 15.0, 'Proteína magra equivalente', TRUE),
  ('10000000-0000-0000-0000-000000000009', 'fish', 'chicken', 'PROTEIN', 100.0, 15.0, 'Proteína magra equivalente', TRUE),
  ('10000000-0000-0000-0000-000000000010', 'oats', 'whole-wheat-bread', 'CARBS', 60.0, 20.0, 'Desayuno equivalente por carbohidratos', TRUE);
