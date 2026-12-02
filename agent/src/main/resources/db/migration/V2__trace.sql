ALTER TABLE agent_run ADD COLUMN trace_id text;

ALTER TABLE agent_step
    ADD COLUMN provider   text,
    ADD COLUMN model      text,
    ADD COLUMN latency_ms int,
    ADD COLUMN tokens_in  int,
    ADD COLUMN tokens_out int,
    ADD COLUMN error      text;

ALTER TABLE agent_step DROP CONSTRAINT agent_step_kind_check;
ALTER TABLE agent_step ADD CONSTRAINT agent_step_kind_check
    CHECK (kind IN ('GATHER', 'GROUP', 'DIAGNOSE', 'VALIDATE', 'ACT', 'REPORT'));
