CREATE SCHEMA IF NOT EXISTS arena_read;

CREATE TABLE IF NOT EXISTS arena_read.fact (
    kind text NOT NULL,
    id text NOT NULL,
    aggregate_id text NOT NULL,
    version bigint NOT NULL,
    occurred_at timestamptz NOT NULL,
    body jsonb NOT NULL,
    PRIMARY KEY (kind, id)
);
CREATE INDEX IF NOT EXISTS arena_fact_aggregate_at ON arena_read.fact (kind, aggregate_id, occurred_at DESC);
CREATE INDEX IF NOT EXISTS arena_fact_at ON arena_read.fact (kind, occurred_at DESC);

CREATE TABLE IF NOT EXISTS arena_read.latest (
    kind text NOT NULL,
    aggregate_id text NOT NULL,
    version bigint NOT NULL,
    occurred_at timestamptz NOT NULL,
    body jsonb NOT NULL,
    PRIMARY KEY (kind, aggregate_id)
);
CREATE INDEX IF NOT EXISTS arena_latest_at ON arena_read.latest (kind, occurred_at DESC);

CREATE TABLE IF NOT EXISTS arena_read.hex (
    h3 text PRIMARY KEY,
    lon double precision NOT NULL,
    lat double precision NOT NULL
);
CREATE INDEX IF NOT EXISTS arena_hex_viewport ON arena_read.hex (lon, lat);

CREATE TABLE IF NOT EXISTS arena_read.ranking_revision (
    singleton boolean PRIMARY KEY DEFAULT true CHECK (singleton),
    revision bigint NOT NULL DEFAULT 0
);
INSERT INTO arena_read.ranking_revision DEFAULT VALUES ON CONFLICT DO NOTHING;

CREATE TABLE IF NOT EXISTS arena_read.detector_label (
    day date NOT NULL,
    player_id text NOT NULL,
    cheating boolean NOT NULL,
    PRIMARY KEY(day, player_id)
);
CREATE TABLE IF NOT EXISTS arena_read.false_positive_zone (
    zone text PRIMARY KEY,
    rules jsonb NOT NULL CHECK (jsonb_typeof(rules) = 'array')
);

-- proposal_view (design 3.9): each proposal's ProposalCreated body overlaid with its latest state.
CREATE OR REPLACE VIEW arena_read.proposal_view AS
SELECT state.aggregate_id AS proposal_id, state.occurred_at,
  COALESCE(created.body, '{}'::jsonb) || state.body
    || COALESCE(jsonb_build_object('createdAt', created.body->'occurredAt'), '{}'::jsonb) AS body
FROM arena_read.latest state
LEFT JOIN LATERAL (
  SELECT body FROM arena_read.fact creation
  WHERE creation.kind = 'proposal' AND creation.aggregate_id = state.aggregate_id
    AND creation.body->>'type' = 'ProposalCreated'
  ORDER BY creation.version LIMIT 1
) created ON true
WHERE state.kind = 'proposal';
