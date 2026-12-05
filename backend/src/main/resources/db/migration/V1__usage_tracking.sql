-- Milestone 1: usage tracking.
-- Times are stored as ISO-8601 text in UTC (for example 2026-11-30T04:15:00Z), which sorts correctly as text.

-- One account's paid allowance on a provider. Mirrors config/plans.yaml.
CREATE TABLE plan (
    id           TEXT PRIMARY KEY,   -- slug from plans.yaml, e.g. 'claude-max'
    provider     TEXT NOT NULL,      -- e.g. 'anthropic', 'openai', 'google'
    name         TEXT NOT NULL,
    monthly_cost REAL,
    currency     TEXT
);

-- A budget that resets on a schedule. One plan has several windows (5-hour, weekly, ...).
CREATE TABLE usage_window (
    id             TEXT PRIMARY KEY, -- '<plan id>.<kind>', e.g. 'claude-max.five_hour'
    plan_id        TEXT NOT NULL REFERENCES plan (id),
    kind           TEXT NOT NULL,    -- e.g. 'five_hour', 'seven_day'
    length_minutes INTEGER,
    limit_unit     TEXT NOT NULL DEFAULT 'percent'
);

-- One reading of how much of a window is spent. Append-only time series.
CREATE TABLE usage_sample (
    id           INTEGER PRIMARY KEY AUTOINCREMENT,
    window_id    TEXT NOT NULL REFERENCES usage_window (id),
    taken_at     TEXT NOT NULL,
    used_percent REAL NOT NULL,
    resets_at    TEXT,               -- when the window resets, if the source reports it
    source       TEXT NOT NULL,      -- oauth_usage, cli, logs, own_runs, manual
    note         TEXT
);

CREATE INDEX usage_sample_window_time ON usage_sample (window_id, taken_at);

-- Audit log: scheduler ticks, source failures, later dispatches and pauses.
CREATE TABLE event (
    id      INTEGER PRIMARY KEY AUTOINCREMENT,
    at      TEXT NOT NULL,
    type    TEXT NOT NULL,
    message TEXT NOT NULL
);

CREATE INDEX event_type_time ON event (type, at);
