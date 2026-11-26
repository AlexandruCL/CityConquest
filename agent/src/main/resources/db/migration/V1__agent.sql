CREATE TABLE agent_run (
    id          text PRIMARY KEY,
    day         date,
    dry_run     boolean,
    status      text,
    started_at  timestamptz,
    finished_at timestamptz,
    case_count  int,
    summary     text,
    result      jsonb
);

CREATE TABLE agent_step (
    id     bigserial PRIMARY KEY,
    run_id text REFERENCES agent_run,
    seq    int,
    kind   text CHECK (kind IN ('GATHER', 'GROUP', 'VALIDATE', 'ACT', 'REPORT')),
    tool   text,
    input  jsonb,
    output jsonb,
    at     timestamptz
);

CREATE TABLE proposal_link (
    dedupe_key  text PRIMARY KEY,
    run_id      text,
    tool        text,
    proposal_id text,
    created_at  timestamptz
);

CREATE TABLE agent_lease (
    name       text PRIMARY KEY,
    run_id     text,
    expires_at timestamptz
);
