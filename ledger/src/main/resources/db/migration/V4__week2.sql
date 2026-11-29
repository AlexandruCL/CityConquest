INSERT INTO season (id, starts_at, ends_at, hexes) VALUES
    ('S1', '2026-11-01T00:00:00Z', '2027-02-01T00:00:00Z', '[]');

ALTER TABLE proposal
    ADD COLUMN created_at timestamptz NOT NULL DEFAULT now(),
    ADD CONSTRAINT proposal_status_check
        CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED', 'APPLIED', 'EXPIRED')),
    ADD CONSTRAINT proposal_type_check
        CHECK (type IN ('SANCTION', 'CASE_DISMISSAL', 'CAPTURE_HOLD'));

ALTER TABLE capture_hold ADD COLUMN starts_at timestamptz NOT NULL;
CREATE INDEX capture_hold_player_starts ON capture_hold (player_id, starts_at);

ALTER TABLE sanction
    ADD CONSTRAINT sanction_player_fk FOREIGN KEY (player_id) REFERENCES player (id);
ALTER TABLE capture_hold
    ADD CONSTRAINT capture_hold_player_fk FOREIGN KEY (player_id) REFERENCES player (id);
