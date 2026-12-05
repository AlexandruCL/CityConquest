-- MANUAL: POST /v1/runs; SIGNAL: the capture-hold trigger on fairplay.signals.v1.
ALTER TABLE agent_run ADD COLUMN trigger text NOT NULL DEFAULT 'MANUAL' CHECK (trigger IN ('MANUAL', 'SIGNAL'));
