ALTER TABLE proposal DROP CONSTRAINT proposal_type_check;
ALTER TABLE proposal ADD CONSTRAINT proposal_type_check
    CHECK (type IN ('SANCTION', 'CASE_DISMISSAL', 'CAPTURE_HOLD', 'DETECTOR_RULE', 'HEX_MASK', 'HEX_WEIGHT'));

-- Match start and stop record the match only; points and captures do not depend on it (Alex, Week 4).
CREATE TABLE match (
    id         text PRIMARY KEY,
    status     text NOT NULL CHECK (status IN ('RUNNING', 'STOPPED')),
    started_at timestamptz NOT NULL,
    started_by text NOT NULL,
    stopped_at timestamptz,
    stopped_by text
);
CREATE UNIQUE INDEX match_one_running ON match ((true)) WHERE status = 'RUNNING';
