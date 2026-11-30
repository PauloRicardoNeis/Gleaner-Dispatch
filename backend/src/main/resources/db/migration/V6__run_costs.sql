-- Slice 7: what a run was expected to cost and what it really cost.

-- The estimate the run was started with (the task's own guess, or the blend with past runs),
-- in percent of the plan's longest window. The 1.5x stop is measured against it.
ALTER TABLE run ADD COLUMN estimate_percent REAL;

-- How much the plan's longest window rose between the reading before and the reading after
-- the run. Null when it could not be measured (no fresh readings, no rise, a reset in between).
ALTER TABLE run ADD COLUMN actual_cost_percent REAL;

-- The window those two numbers are a percentage of.
ALTER TABLE run ADD COLUMN cost_window_id TEXT;
