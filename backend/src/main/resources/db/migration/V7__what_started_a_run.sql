-- What started a run, so the dashboard can say exactly why a run began.

-- The run a live dispatch decision started. Set only on 'launched' rows. Older rows have none:
-- they are not matched to runs at all.
ALTER TABLE dispatch_decision ADD COLUMN run_id INTEGER REFERENCES run (id);

CREATE INDEX dispatch_decision_run ON dispatch_decision (run_id);

-- How the run was started: 'dispatched' (the dispatcher picked it) or 'run_now' (the owner,
-- through POST /api/tasks/{id}/run-now or gleaner run-now). Null for runs from before this column.
ALTER TABLE run ADD COLUMN trigger TEXT;
