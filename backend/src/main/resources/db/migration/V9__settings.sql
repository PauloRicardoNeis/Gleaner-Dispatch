-- Switches the owner flips while the app runs, on the Settings page: dry run or live, and usage
-- collectors and their sources on or off. A row here wins over the starting value from
-- application.yaml; no row means "as application.yaml says". Kept in the database, like a
-- pause, so a switch survives a restart.
CREATE TABLE setting (
    key        TEXT PRIMARY KEY,  -- 'dispatch.mode', 'collector.claude', 'collector.claude.oauth-usage'
    value      TEXT NOT NULL,     -- 'live' or 'dry_run'; 'on' or 'off'
    changed_at TEXT NOT NULL
);
