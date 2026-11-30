-- Slice 5: the dry-run dispatcher and the pause switch.

-- The kill switch. One row per thing that is paused; no row means "not paused".
-- Kept in the database so a pause survives a restart.
CREATE TABLE pause (
    scope     TEXT PRIMARY KEY,  -- 'all' for everything, otherwise a plan id
    paused_at TEXT NOT NULL,
    reason    TEXT               -- free text from whoever paused it; may be null
);

-- What the dispatcher decided, one row per candidate task per scheduler tick.
-- Append-only; rows older than gleaner.dispatch.keep-decisions are deleted.
CREATE TABLE dispatch_decision (
    id               INTEGER PRIMARY KEY AUTOINCREMENT,
    tick             INTEGER NOT NULL,  -- counts dispatcher passes; all rows of one pass share it
    at               TEXT NOT NULL,
    mode             TEXT NOT NULL,     -- dry_run, live
    task_id          TEXT,              -- null on an 'idle' row
    task_title       TEXT,              -- the title at the time, so old rows stay readable
    executor_id      TEXT,              -- the executor picked for the task; null when none had room
    plan_id          TEXT,              -- that executor's plan
    decision         TEXT NOT NULL,     -- would_run, launched, skipped, idle (no task was looked at)
    reason           TEXT NOT NULL,     -- plain sentence: why this executor, or why not
    spendable_before REAL,              -- the plan's budget left in this tick before this task
    estimate_percent REAL               -- the task's estimated cost
);

CREATE INDEX dispatch_decision_tick ON dispatch_decision (tick);
CREATE INDEX dispatch_decision_time ON dispatch_decision (at);
