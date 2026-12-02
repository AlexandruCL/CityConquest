CREATE INDEX capture_contributors ON capture USING gin (contributors jsonb_path_ops);
CREATE INDEX sanction_player_starts ON sanction (player_id, starts_at);

ALTER TABLE domain_event ADD COLUMN traceparent text;

ALTER TABLE hex ADD CONSTRAINT hex_weight_check CHECK (weight BETWEEN 0 AND 10);
