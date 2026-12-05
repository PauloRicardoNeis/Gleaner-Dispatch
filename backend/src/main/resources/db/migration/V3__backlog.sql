-- Slice 4: the backlog. Executors and routes mirror config/routes.yaml, tasks mirror config/tasks/*.yaml.
-- The YAML files are the source of truth for definitions; the database adds what happens over time
-- (task status, last run). Rows are never deleted, because runs will point at them later.

-- Something that can do a task on a plan, e.g. the Claude Code CLI on this computer.
CREATE TABLE executor (
    id       TEXT PRIMARY KEY,              -- slug from routes.yaml, e.g. 'claude-code-local'
    plan_id  TEXT NOT NULL REFERENCES plan (id),
    type     TEXT NOT NULL,                 -- claude_code, codex, codex_cloud, api
    location TEXT NOT NULL DEFAULT 'local', -- which runner holds the sign-in; only 'local' for now
    skills   TEXT NOT NULL DEFAULT '',      -- comma-separated task kinds it can do, e.g. 'code,chat'
    model    TEXT,                          -- model name to ask for, or NULL for the tool's default
    active   INTEGER NOT NULL DEFAULT 1     -- 0 once the executor is gone from routes.yaml
);

-- A named, ordered list of executors. A task names one route; the first executor with room wins.
CREATE TABLE route (
    id     TEXT PRIMARY KEY,                -- slug from routes.yaml, e.g. 'code-default'
    name   TEXT NOT NULL,
    active INTEGER NOT NULL DEFAULT 1       -- 0 once the route is gone from routes.yaml
);

CREATE TABLE route_executor (
    route_id    TEXT NOT NULL REFERENCES route (id),
    position    INTEGER NOT NULL,           -- 0 is tried first
    executor_id TEXT NOT NULL REFERENCES executor (id),
    PRIMARY KEY (route_id, position)
);

-- A unit of work waiting for capacity. Evergreen templates are tasks with tier = 'evergreen'.
CREATE TABLE task (
    id                    TEXT PRIMARY KEY, -- slug, e.g. 'tests-billing-module'

    -- Definition: copied from the YAML file on every sync.
    title                 TEXT NOT NULL,
    tier                  TEXT NOT NULL,    -- scheduled, backlog, evergreen
    rank                  INTEGER NOT NULL, -- lower runs first within the tier
    kind                  TEXT NOT NULL,    -- code, chat, asset
    prompt                TEXT NOT NULL,
    workspace_repo        TEXT,
    workspace_base_branch TEXT,
    delivery              TEXT NOT NULL,    -- branch, commit, pull_request, cloud_agent, file
    estimate_cost_percent REAL NOT NULL,    -- share of a weekly window
    max_minutes           INTEGER NOT NULL, -- wall-clock limit for one run
    route_id              TEXT NOT NULL REFERENCES route (id),
    parent_task_id        TEXT REFERENCES task (id), -- the evergreen task that spawned this one
    needs_review          INTEGER NOT NULL DEFAULT 0, -- 1: starts as 'needs_review' instead of 'ready'
    enabled               INTEGER NOT NULL DEFAULT 1, -- 0: never dispatched (a switch in the YAML file)
    deadline              TEXT,             -- soft deadline (scheduled tier)
    every                 TEXT,             -- evergreen: shortest time between runs, ISO-8601 duration
    spawn_tier            TEXT,             -- output.spawn_tasks: settings for tasks this one files
    spawn_route_id        TEXT,
    spawn_needs_review    INTEGER,
    source                TEXT NOT NULL DEFAULT 'yaml', -- yaml (written by hand) or api (POST /api/tasks)
    file                  TEXT,             -- file name inside config/tasks

    -- Runtime: lives only here and survives reloads of the YAML.
    status                TEXT NOT NULL,    -- needs_review, ready, running, done, failed, cancelled, paused, removed
    last_run_at           TEXT,             -- evergreen: when it last ran
    created_at            TEXT NOT NULL,
    updated_at            TEXT NOT NULL
);

CREATE INDEX task_status ON task (status);
