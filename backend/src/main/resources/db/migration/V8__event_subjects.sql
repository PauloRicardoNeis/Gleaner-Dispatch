-- What an event is about and who caused it, so a client can act on events without reading their
-- text: the desktop app notifies about finished runs, tasks waiting for review, broken usage
-- sources, and pauses it did not make itself (see docs/desktop.md).
ALTER TABLE event ADD COLUMN run_id INTEGER;
ALTER TABLE event ADD COLUMN task_id TEXT;
-- Who caused it, when it was a request: "desktop", "dashboard", "cli", or "api" for any other
-- caller. Null for what the app did by itself.
ALTER TABLE event ADD COLUMN actor TEXT;
