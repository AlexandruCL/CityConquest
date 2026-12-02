ALTER TABLE hex DROP CONSTRAINT hex_weight_check;
UPDATE hex SET weight = 1 WHERE weight < 0.25 OR weight > 3;
ALTER TABLE hex ALTER COLUMN weight TYPE numeric(4,2);
ALTER TABLE hex ALTER COLUMN weight SET DEFAULT 1;
ALTER TABLE hex ADD CONSTRAINT hex_weight_check CHECK (weight BETWEEN 0.25 AND 3);
ALTER TABLE team_points ALTER COLUMN points TYPE numeric(12,2);
