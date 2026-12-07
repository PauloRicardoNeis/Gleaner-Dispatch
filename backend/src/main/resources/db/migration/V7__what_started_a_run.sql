-- The run a live dispatch decision started, so the dashboard can show exactly why a run began.
-- Set only on 'launched' rows. Older rows have none: they are not matched to runs at all.
ALTER TABLE dispatch_decision ADD COLUMN run_id INTEGER REFERENCES run (id);

CREATE INDEX dispatch_decision_run ON dispatch_decision (run_id);
