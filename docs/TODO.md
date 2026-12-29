# Gleaner Dispatch MVP to-do list

The whole MVP, cut into slices small enough to review one at a time. Each slice is one commit
(or one pull request) and builds on the one before it. The design behind every item is in the
[MVP spec](https://claude.ai/artifact/JFd5XPJo5btWr2RVFZx86N).

Legend: `[x]` done, `[~]` built but not yet proven against the real provider or tool, `[ ]` not started.

## Slices

### 1. Backend skeleton and usage tracking
- [x] Spring Boot project (Java 21, Gradle, SQLite, Flyway), package layout from the spec
- [x] Plans and windows loaded from `config/plans.yaml`
- [x] Store and list usage samples, manual entry through the API
- [x] 15-minute scheduler tick, event log, `/api/status`

### 2. Forecast
- [x] Per-plan caution settings in `plans.yaml` (percentile, start reserve, floor, protected hours)
- [x] Burn-rate baseline per hour of the week, learned from past samples
- [x] Leftover at reset as a range (p10, p50, p90), reserve that shrinks toward the reset, spendable percent
- [x] Cold start rule: with too little history, nothing is spendable
- [x] Forecast history table, and a score of each forecast against what really happened at the reset
- [x] Forecast endpoints

### 3. Usage collectors
- [~] Source chain per provider: try the best source, fall back to the next, keep the last good reading
- [~] Claude: OAuth usage endpoint with the Claude Code sign-in
- [~] Codex: `codex app-server` rate limits, falling back to session log files
- [~] One `source_failure` event when a source breaks, one when it recovers (no spam every tick)

### 4. Backlog
- [x] Task YAML files in `config/tasks/` (one-off tasks and evergreen templates)
- [x] Routes and executors in `config/routes.yaml`
- [x] Database mirror of tasks, routes, executors; task status lives in the database
- [x] Three tiers (scheduled, backlog, evergreen), manual rank, deadline promotion, `needs_review`
- [x] Task endpoints, including `POST /api/tasks` so other agents can file work

### 5. Dry-run dispatcher and kill switch
- [x] Spendable rule per plan: every window must have room, the tightest one wins
- [x] Pick tasks in tier order, first executor in the route with room, one run per plan at a time
- [x] Dry-run mode (the default): write "would run X on Y" to the event log, run nothing
- [x] Pause everything, pause one plan (API)

### 6. Runner and the Claude Code executor
- [~] Executor interface and job hand-off between control plane and runner
- [x] Claude Code headless run in a fresh git worktree and branch, never on main (tried once with the real CLI on Linux)
- [~] Wall-clock timeout, transcript saved per run, `run` table
- [~] Delivery: branch, commit, draft pull request, or a file in the outbox

### 7. Real dispatch
- [~] Dispatcher hands jobs to the runner when dry-run is switched off
- [~] Usage before and after each run; stop a run at 1.5× its estimate
- [~] Estimates refined from past runs of the same kind
- [~] Forecast excludes usage the app itself caused
- [~] Evergreen tasks: `every` interval, spawned follow-up tasks that wait for review

### 8. Command line
- [x] `status`, `tasks`, `add-task`, `pause`, `resume` against the local API

### 9. Web dashboard (React + TypeScript + Vite)
- [x] Project scaffold, TypeScript client generated from the backend's OpenAPI description
- [x] Usage page with a usage-over-time graph per window
- [x] Forecast page: leftover range and spendable amount per plan
- [x] Backlog page: list, add, approve, reorder, cancel
- [x] Runs and events page; pause buttons
- [x] Served by the backend at `http://localhost:8080/` in the built app
- [x] Redesign from the UI design spec: Mantine themed to the look; Today as home; Plans (Usage and
      Forecast merged, usage and forecast chart); Backlog as the hybrid table (group by plan or
      status, plan capacity headers, ready vs waiting) with the task form in the inspector; Runs with
      live output; full run page; Settings; ⌘K command search; keyboard shortcuts; phone layouts;
      demo mode (`npm run dev:demo`)

### 10. Breadth (spec milestone 5)
- [~] Codex local executor (`codex exec`, on a flow shared with Claude Code; its command line was checked against `--help` only)
- [~] Gemini usage collector: Gemini CLI's Code Assist quota call with its Google sign-in (see docs/collectors.md); tested against a fake endpoint only
- [ ] Cloud agent executors (Claude Code on the web, Codex cloud)
- [x] Asset deliverables: asset tasks run in an empty folder where the agent may write, and the files it leaves go to `outbox/<task>-run-<id>/` (docs/runner.md); proven with a fake agent only
- [~] Desktop app (`desktop/`, Tauri 2): window and tray around a backend it starts on a bundled
      Java runtime, or attaches to; see docs/desktop.md for what was run where (the tray and the
      Windows and macOS windows were never looked at by a person)
- [~] Desktop notifications (runs, review, usage readings, pauses made elsewhere), each told once
      across restarts; the decision is tested end to end on all three systems, but no
      notification was ever seen on screen or clicked
- [~] Desktop "Start at sign-in" (tray tick box; Run key, launch agent or XDG autostart entry);
      writing and removing the entry is tested on all three systems, a real sign-in never tried
- [ ] Desktop updates: wired but off until a signing key and an update address exist (steps in
      docs/desktop.md, "Updates"; only Paulo can make the key and add the secret)
- [~] Run as a background service on login (`service/`, see docs/service.md; the Windows scripts were tried with a throw-away copy, the scheduled task was never registered, and the Linux and macOS templates are untried)

## Known gaps and follow-ups

- [~] Claude fallback source: Claude Code's status line posts its `rate_limits` to `POST /api/collectors/claude/statusline` (see docs/collectors.md); tested with a recorded object only. Reading the `/usage` screen is not built
- [ ] Plans without a working collector get no overrun stop and no learned costs (manual readings are too sparse)
- [ ] A draft pull request has never been opened for real (`gh pr create` was only checked against its help text)
- [x] The dashboard's API types were not regenerated after slice 7 (new optional run fields, `/api/estimates`)
- [x] Any field of a task can be edited through the API, the command line and the dashboard (`PATCH /api/tasks/{id}`)
- [x] Dashboard: "why now" of a run comes from the run id on its dispatch decision, and a run says whether it was started by hand
- [x] Dashboard: the Settings page edits what it shows. Plans (name, cost, caution) and routes and executors are
      written into `plans.yaml` and `routes.yaml` in place, comments kept (`PATCH /api/plans/{id}`,
      `/api/routes/{id}`, `/api/executors/{id}`); dry run or live and the collectors' switches are stored in the
      database (`POST /api/dispatch/mode`, `PATCH /api/collectors/…`). Tried by hand against a throw-away
      backend on Windows. The Settings pictures of the visual tests still have to be made anew in the
      Playwright container (frontend/visual/README.md)
- [ ] Settings page: adding and removing plans, windows, routes and executors is still done in the files by hand
- [ ] The command line has no `mode` command and no collector switches yet (the API has both)
- [x] Dashboard: Storybook entries and visual regression tests (step 10 of the UI implementation plan; frontend/visual/README.md)
- [ ] Dashboard: a light theme. A draft exists only in the catalogue (`src/theme/tokens.css`), waiting for a design review
- [x] Dashboard: automated accessibility checks (axe-core, WCAG 2.2 A/AA) of every page in CI; frontend/a11y/README.md
- [ ] Dashboard: accessibility checks a machine cannot do (screen reader reading order, keyboard-only use, 200 % zoom) were never done
- [x] Windows: the runner starts and stops programs correctly (program lookup, argument quoting, batch files,
      environment names, killing the process tree), all backend tests run on Windows, and so does the `npm.cmd` build step
- [x] Windows: `gleaner.cmd` works and finds a Java 21 by itself
- [x] The app finds its config and data folders wherever it is started from (it used to run empty when started outside `backend/`)
- [ ] Windows: no real Claude Code or Codex run has been made there; everything about starting agents is proven with fake programs only
- [ ] The Codex sandbox was not tried: what `workspace-write` really allows, and whether it is enforced on Windows
- [x] `main` branch exists and CI runs on GitHub (Linux and Windows for the backend)
- [x] Web pages in a browser could reach the local API (a cross-site POST to 127.0.0.1 needs no preflight, so a site could press "run now"; DNS rebinding could read it): requests must be addressed to localhost and changes must not come from another site (`LocalOriginGuard`)

## Things only Paulo can check

These need the real sign-ins on Paulo's computer, so they cannot be proven in a cloud sandbox.

The app was first run on Paulo's computer on 2026-12-06 (Windows, dry run, a throw-away data folder): the
dashboard, the command line and a failing run all behaved.

- [ ] Claude OAuth usage endpoint returns readings with the local Claude Code sign-in (tried: the sign-in file
      had expired on 2026-12-03, so the source reported itself broken with a clear message; sign in to Claude
      Code again and check `gleaner collectors`)
- [x] `codex app-server` rate limits call works with the installed Codex version (Codex CLI 0.169.1 on Windows:
      both windows read)
- [ ] An asset task on real Claude Code and Codex: `Edit(./**)` lets Claude Code write in its folder and nowhere else, and Codex's `workspace-write` sandbox does the same
- [ ] Codex asset tasks: the three `-c sandbox_workspace_write...` overrides (no extra writable folders, no temporary folders) are accepted by a real `codex exec`, win over `~/.codex/config.toml`, and the final answer file is still written (docs/runner.md, "The command line")
- [ ] Gemini quota call returns readings with the local Gemini CLI Google sign-in (sign in with `gemini`, start Gleaner, check the Plans page and the event log for `gemini/` failures)
- [ ] Claude Code status line posts reach Gleaner and show `Gleaner · 5h …` (set `statusLine` as in docs/collectors.md, ask Claude one thing, look at the Plans page: samples marked STATUSLINE appear only when the usage endpoint fails)
- [ ] Claude Code headless flags and allowed-tools list behave as expected on a real repo
- [ ] Plan names and windows in `config/plans.yaml` match the real subscriptions
- [ ] Reading Claude usage every 2 minutes during a run does not hit a rate limit
- [ ] A week of dry-run decisions looks sensible before switching `gleaner.dispatch.mode` to `live`
- [ ] Caution numbers, after a week or two of real readings
- [ ] The desktop app on Windows: install, window, tray, Quit with a run in progress
      (steps in docs/desktop.md, "First things to try on Windows")
