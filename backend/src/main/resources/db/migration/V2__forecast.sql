-- Milestone 2: the forecast.

-- Caution settings per plan, mirrored from config/plans.yaml (see usage.Caution).
ALTER TABLE plan ADD COLUMN caution_percentile      REAL NOT NULL DEFAULT 10;  -- which forecast percentile to trust, 10 = careful
ALTER TABLE plan ADD COLUMN caution_start_reserve   REAL NOT NULL DEFAULT 20;  -- percent kept back at the start of a window
ALTER TABLE plan ADD COLUMN caution_floor           REAL NOT NULL DEFAULT 10;  -- percent kept back right at the reset
ALTER TABLE plan ADD COLUMN caution_protected_hours REAL NOT NULL DEFAULT 0;   -- no spending in the last N hours of a window

-- One row per window per scheduler tick: the predicted leftover at the next reset.
-- Append-only, so each forecast can later be scored against what really happened.
CREATE TABLE forecast (
    id                  INTEGER PRIMARY KEY AUTOINCREMENT,
    window_id           TEXT NOT NULL REFERENCES usage_window (id),
    computed_at         TEXT NOT NULL,
    resets_at           TEXT NOT NULL,     -- the reset this forecast is about
    used_percent        REAL NOT NULL,     -- latest reading when the forecast was made
    leftover_p10        REAL,              -- pessimistic: 9 times out of 10 the real leftover should be at least this
    leftover_p50        REAL,              -- the middle guess
    leftover_p90        REAL,              -- optimistic
    caution_percentile  REAL NOT NULL,     -- the plan's setting at the time
    leftover_at_caution REAL,              -- leftover at that percentile
    reserve_percent     REAL NOT NULL,     -- kept back for the owner at this point of the window
    spendable_percent   REAL NOT NULL,     -- max(0, leftover_at_caution - reserve_percent), or 0 when not trusted
    protected           INTEGER NOT NULL,  -- 1 inside the plan's protected last hours
    status              TEXT NOT NULL,     -- ok, cold_start, stale
    basis               TEXT NOT NULL,     -- one plain sentence: what the numbers rest on, or why nothing is spendable
    basis_pairs         INTEGER NOT NULL,  -- sample pairs the baseline learned from
    basis_hours         REAL NOT NULL,     -- hours of history those pairs cover
    basis_cycles        INTEGER NOT NULL,  -- window cycles seen in that history
    actual_leftover     REAL,              -- filled in after the reset: 100 - last used_percent before it
    scored_at           TEXT               -- when the row was looked at after its reset; null = not yet
);

CREATE INDEX forecast_window_time ON forecast (window_id, computed_at);
CREATE INDEX forecast_unscored ON forecast (scored_at, resets_at);
