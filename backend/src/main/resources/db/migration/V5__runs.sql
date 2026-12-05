-- Slice 6: runs. One row per attempt to do a task on an executor. The row is written by the
-- control plane (dispatch.RunService); the runner only reports back what happened.
-- (V4 belongs to the dispatcher slice.)

CREATE TABLE run (
    id              INTEGER PRIMARY KEY AUTOINCREMENT,
    task_id         TEXT NOT NULL REFERENCES task (id),
    executor_id     TEXT NOT NULL REFERENCES executor (id),
    plan_id         TEXT NOT NULL REFERENCES plan (id), -- the plan whose quota the run spends
    status          TEXT NOT NULL,    -- queued, running, succeeded, failed, timed_out, cancelled
    created_at      TEXT NOT NULL,    -- when the run was handed to the runner
    started_at      TEXT,             -- when the runner began working on it
    ended_at        TEXT,
    usage_before    TEXT,             -- JSON: the plan's windows and their used percent when the run was created
    usage_after     TEXT,             -- JSON: the same when it ended
    message         TEXT,             -- the outcome in one or two sentences, for the owner
    result_link     TEXT,             -- pull request URL, branch name or outbox file
    branch          TEXT,             -- the branch the run works on (code tasks)
    worktree_path   TEXT,             -- the folder the agent works in
    transcript_path TEXT,             -- everything the agent printed, one JSON object per line
    exit_code       INTEGER,          -- of the agent's process, when it got that far
    prompt          TEXT NOT NULL     -- the prompt exactly as it was sent
);

CREATE INDEX run_status ON run (status);
CREATE INDEX run_task ON run (task_id);
