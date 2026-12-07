ALTER TABLE player ADD CONSTRAINT player_status_check CHECK (status IN ('ACTIVE', 'DELETED'));

CREATE INDEX domain_event_player_joined ON domain_event (aggregate_id) WHERE type = 'PlayerJoined';
CREATE INDEX proposal_pending_created ON proposal (created_at) WHERE status = 'PENDING';
CREATE INDEX hex_bonus_until ON hex (bonus_until) WHERE bonus_until IS NOT NULL;
