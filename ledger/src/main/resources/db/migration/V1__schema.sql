CREATE TABLE team (
    id     text PRIMARY KEY,
    name   text NOT NULL,
    colour text NOT NULL
);

CREATE TABLE player (
    id               text PRIMARY KEY,
    handle           text NOT NULL,
    team_id          text NOT NULL REFERENCES team (id),
    status           text NOT NULL DEFAULT 'ACTIVE',
    sanction_version bigint NOT NULL DEFAULT 0,
    joined_at        timestamptz NOT NULL
);

CREATE TABLE hex (
    h3            text PRIMARY KEY,
    owner_team    text,
    owner_version bigint NOT NULL DEFAULT 0,
    weight        integer NOT NULL DEFAULT 1,
    masked        boolean NOT NULL DEFAULT false,
    bonus_until   timestamptz,
    captured_at   timestamptz
);

CREATE TABLE capture (
    id           text PRIMARY KEY,
    h3           text NOT NULL REFERENCES hex (h3),
    from_team    text,
    to_team      text NOT NULL,
    contributors jsonb NOT NULL,
    engine_ts    timestamptz NOT NULL,
    status       text NOT NULL CHECK (status IN ('ACCEPTED', 'REVERTED')),
    version      bigint NOT NULL
);

CREATE TABLE team_points (
    season_id text NOT NULL,
    team_id   text NOT NULL,
    minute    timestamptz NOT NULL,
    points    bigint NOT NULL,
    PRIMARY KEY (season_id, team_id, minute)
);

CREATE TABLE sanction (
    id          text PRIMARY KEY,
    player_id   text NOT NULL,
    level       text NOT NULL CHECK (level IN ('WARN', 'SHADOW_FLAG', 'SUSPEND_24H', 'SUSPEND_7D')),
    starts_at   timestamptz NOT NULL,
    ends_at     timestamptz,
    proposal_id text NOT NULL
);

CREATE TABLE capture_hold (
    player_id   text NOT NULL,
    until       timestamptz NOT NULL,
    proposal_id text NOT NULL,
    PRIMARY KEY (player_id, until)
);

CREATE TABLE season (
    id        text PRIMARY KEY,
    starts_at timestamptz NOT NULL,
    ends_at   timestamptz NOT NULL,
    hexes     jsonb NOT NULL
);

CREATE TABLE bonus_event (
    id        text PRIMARY KEY,
    starts_at timestamptz NOT NULL,
    ends_at   timestamptz NOT NULL,
    hexes     jsonb NOT NULL
);

CREATE TABLE proposal (
    id         text PRIMARY KEY,
    type       text NOT NULL,
    target_ref text NOT NULL,
    payload    jsonb NOT NULL,
    evidence   jsonb NOT NULL,
    rationale  text NOT NULL,
    status     text NOT NULL,
    dedupe_key text NOT NULL UNIQUE,
    decided_by text,
    version    bigint NOT NULL
);

-- outbox
CREATE TABLE domain_event (
    seq               bigserial PRIMARY KEY,
    event_id          text NOT NULL UNIQUE,
    aggregate_id      text NOT NULL,
    aggregate_version bigint NOT NULL,
    type              text NOT NULL,
    key               text NOT NULL,
    payload           jsonb NOT NULL,
    published_at      timestamptz
);

CREATE INDEX domain_event_unpublished ON domain_event (seq) WHERE published_at IS NULL;

CREATE TABLE processed_command (
    command_id text PRIMARY KEY
);
