-- Grams used for the catalog snapshot. Earlier entries retain an unknown quantity.
ALTER TABLE meal_log_entry ADD COLUMN quantity_g INTEGER CHECK (quantity_g > 0);
