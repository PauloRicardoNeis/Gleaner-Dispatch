# Gleaner Dispatch

Spends the AI subscription quota you would otherwise waste. It watches how much of each plan's
usage window (Claude 5-hour and weekly limits, Codex limits, ...) you have used, forecasts what will
be left at the next reset, and hands leftover capacity to low-priority and evergreen tasks that run
as headless coding agents on their own git branch.

One Java process on your computer does all of it. Every 15 minutes it runs one pass of the loop:

1. **Collect**: read usage from each provider with the sign-ins already on this computer.
2. **Forecast**: predict the leftover at the next reset and how much of it is safe to spend now.
3. **Backlog**: re-read the task files in `config/tasks/`.
4. **Dispatch**: pick tasks that fit the spare capacity. By default this is a **dry run**: it only
   writes down what it would start.
5. **Run** (live mode only): start the agent in a fresh git worktree, with a time limit and an
   allowlist of tools, and deliver a branch, a draft pull request or a file.

The full design is in the [MVP spec](https://claude.ai/artifact/JFd5XPJo5btWr2RVFZx86N). What is
built and what is left is in [docs/TODO.md](docs/TODO.md).

## Run it

You need **Java 21** or newer (a JDK, for example [Temurin 21](https://adoptium.net/temurin/releases/?version=21)).
For the web dashboard you also need **Node 22**, only at build time.

```bash
cd backend
./gradlew build -PwithFrontend                           # Windows: .\gradlew.bat build -PwithFrontend
cd ..
./gleaner serve                                          # Windows: .\gleaner.cmd serve
```

`gleaner serve` runs the built jar from `backend/` with the first Java 21 it finds
(`GLEANER_JAVA_HOME`, `JAVA_HOME`, the `PATH`; on Windows also `%USERPROFILE%\.jdks` and the JDK
folders under Program Files), skipping older ones. When `java` on your `PATH` is already 21,
`java -jar build/libs/gleaner-dispatch-0.1.0.jar` from `backend/` does the same.
The app finds its `config/` and `data/` folders by itself, wherever it is started from;
`GLEANER_HOME` (the folder that holds `config/`), `GLEANER_CONFIG_DIR` and `GLEANER_DATA_DIR`
override that. Only one copy runs on a data folder at a time: the running one holds a lock on
`data/backend.lock`, and a second one started on the same folder (on any port) stops at once and
says so, because two would both dispatch tasks and write the same database.

Then open:

- http://localhost:8080/ for the dashboard (Today, Plans, Backlog, Runs, Settings)
- http://localhost:8080/swagger-ui.html to see and try every API endpoint

Without Node, leave out `-PwithFrontend`: the backend builds and runs the same, with the API and
the command line but no dashboard. Stop it with Ctrl+C. Data stays in `data/` (a SQLite file, run
transcripts, the outbox; not in Git). The API listens on 127.0.0.1 only, since there is no login.
Web pages open in your browser cannot use it either: a request must be addressed to `localhost`,
`127.0.0.1` or `::1`, and one that changes something must not come from another site (its
`Origin`, when it has one, must be the address the request goes to, port included, so a page
served by another program on another localhost port is refused too). The dashboard, the desktop
app, the Vite dev server and the CLI pass; set `gleaner.api.allowed-hosts` to add a name, for
example to reach the API from your phone later, and `gleaner.api.allowed-origins` to let a page
served elsewhere (a dev server on another port) change things.

In IntelliJ IDEA: File → Open → pick the `backend` folder, then run `GleanerDispatchApplication`.

### As a desktop app

`desktop/` holds a desktop app for Windows, Linux and macOS: a window with the dashboard and an
icon in the tray, with its own Java inside, so nothing else needs to be installed. It starts the
backend itself, or shows the one already running on the port. Its installers are built by CI.
[docs/desktop.md](docs/desktop.md) explains where it keeps its files, what the tray does, how to
build it yourself, and what has and has not been tried on each system.

### Keep it running

The app only reads usage and spends leftover quota while it runs. To start it whenever you sign in,
without a terminal window, use the scripts in `service/`: on Windows
`service\windows\gleaner-service.cmd install`, on Linux a systemd user unit, on macOS a launchd
agent. [docs/service.md](docs/service.md) explains them, where the log is, what happens while the
computer sleeps, and how to update.

### On Windows

Everything works from PowerShell or `cmd`: use `.\gradlew.bat` for `./gradlew` and `.\gleaner.cmd`
for `./gleaner` (PowerShell runs a script from the current folder only with the `.\` in front). Agents are started differently on Windows, and `claude`, `git` and `gh` are best
installed as real programs (`.exe`) rather than `.cmd` files: see "On Windows" in
[docs/runner.md](docs/runner.md).

## First steps on your computer

Nothing here has been checked against real accounts yet; these steps are that check.

1. **Fix your plans.** `config/plans.yaml` lists plans, their windows and the caution settings.
   The plan names in it are guesses. Names, costs and caution can also be changed on the
   dashboard's Settings page, which writes them into the same file.
2. **Check the automatic readings.** Start the app, wait for the first tick (10 seconds), then run
   `./gleaner collectors` and `./gleaner status`. The checklist in
   [docs/collectors.md](docs/collectors.md) covers what to do when a source says broken.
3. **Let it watch for a day.** The forecast is in "cold start" until a window has 24 hours of
   readings, and nothing is spendable until then.
4. **Add tasks.** Copy a file from `config/tasks/examples/` to `config/tasks/` and edit it, or use
   the Backlog page or `./gleaner add-task`. See [docs/tasks.md](docs/tasks.md).
5. **Try one run by hand.** `./gleaner run-now <task id>` starts a real agent run regardless of the
   forecast, on a new branch `gleaner/<task>-<run>`. Follow the walkthrough in
   [docs/runner.md](docs/runner.md).
6. **Watch the dry run.** The Runs page and `./gleaner dispatch` show what the dispatcher would
   start and why it skips the rest.
7. **Go live** when the dry run looks sensible: on the dashboard's Settings page, switch
   **Dispatch mode** to live. The choice is stored, so it holds after a restart and when the app
   starts at sign-in. (`gleaner.dispatch.mode` in `application.yaml` only sets the mode the app
   starts in until you have switched once; see [docs/dispatch.md](docs/dispatch.md).)
   `./gleaner pause` or "Pause all" in the dashboard's top bar stops everything.

## Command line

With the backend running, `./gleaner` (Windows: `.\gleaner.cmd`) talks to it over the local API:

```bash
./gleaner status                      # usage, forecast and spendable amount per window
./gleaner tasks                       # the backlog
./gleaner add-task --title "..." --kind chat --prompt "..."
./gleaner approve <id>
./gleaner sample claude-max.five_hour 37 --resets-at 2026-11-30T19:00:00Z
./gleaner dispatch                    # what the dispatcher decided on the last tick
./gleaner runs
./gleaner pause                       # stop spending; ./gleaner resume to continue
```

`./gleaner help` lists everything; details are in [docs/cli.md](docs/cli.md).

## Other agents can file work

```bash
curl -X POST localhost:8080/api/tasks -H 'Content-Type: application/json' -d '{
  "title": "Investigate the flaky login test", "kind": "code",
  "prompt": "Find out why LoginTest fails one run in ten.",
  "workspace": {"repo": "~/code/my-app", "baseBranch": "main"}, "delivery": "pull_request"}'
```

Tasks filed this way wait as `needs_review` until you approve them.

## Where things are explained

| Topic | Read |
| --- | --- |
| Reading usage from Claude, Codex and Gemini, and how to verify it | [docs/collectors.md](docs/collectors.md) |
| How the leftover and the spendable amount are worked out | [docs/forecast.md](docs/forecast.md) |
| Task files, routes and executors, field by field | [docs/tasks.md](docs/tasks.md) |
| How the dispatcher picks tasks, dry run and live mode, pausing | [docs/dispatch.md](docs/dispatch.md) |
| How agents are run and fenced in | [docs/runner.md](docs/runner.md) |
| Every command of `./gleaner` | [docs/cli.md](docs/cli.md) |
| Starting it at sign-in and keeping it running | [docs/service.md](docs/service.md) |
| The desktop app (window, tray, installers) | [docs/desktop.md](docs/desktop.md) |
| Working on the dashboard | [frontend/README.md](frontend/README.md) |

Settings live in `backend/src/main/resources/application.yaml`, with a comment on each. The port,
config folder and data folder can also be set with `GLEANER_PORT`, `GLEANER_CONFIG_DIR` and
`GLEANER_DATA_DIR`. What you change day to day is on the dashboard's Settings page: dry run or
live, the collectors' switches, the plans' caution, and the routes and executors. Plans and
routes are written into `config/plans.yaml` and `config/routes.yaml` in place (your comments
stay); the switches are stored in the database.

## How the code is laid out

```
backend/src/main/java/com/gleanerdispatch/
├─ api/          REST controllers (JSON), error responses
├─ usage/        plans, windows, samples; reads config/plans.yaml on startup, edits it for the Settings page
├─ forecast/     burn-rate baseline, leftover range, reserve, spendable amount
├─ backlog/      tasks, tiers, routes, executors; reads and edits config/routes.yaml and config/tasks/*.yaml
├─ config/       edits of YAML text that keep comments and layout; file writes that never leave half a file
├─ dispatch/     picks tasks for spare capacity (dry run by default), mode and pause switches, run records
├─ runner/       the part that holds the sign-ins and could move to another machine
│  ├─ collectors/  one per provider: Claude, Codex, Gemini
│  └─ executors/   one per CLI agent: Claude Code
├─ scheduler/    MainLoop: every 15 minutes, collect → forecast → backlog → dispatch
├─ store/        all SQL, by hand with Spring's JdbcClient
└─ cli/          the gleaner command line: an HTTP client for the API, no Spring
backend/src/main/resources/db/migration/   database schema (Flyway)
frontend/        React + TypeScript web dashboard; API types generated from the backend's OpenAPI
config/          YAML you edit by hand or from the dashboard: plans.yaml, routes.yaml, tasks/
data/            SQLite file, transcripts, worktrees, outbox (not in Git)
docs/            to-do list and one page per part
desktop/         the desktop app (Rust, Tauri 2): window, tray, and the backend as its child
service/         start at sign-in: Windows scripts, systemd and launchd templates
version.json     the one version number of the whole project
gleaner, gleaner.cmd   the command line launchers
```

Stack: Java 21, Spring Boot 4.1, SQLite through plain JDBC, Flyway for the schema, springdoc for
the OpenAPI description, React + TypeScript + Vite for the dashboard.

## Development

| Command (from `backend/`) | What it does |
| --- | --- |
| `./gradlew bootRun` | Runs the backend from source |
| `./gradlew test` | Runs the backend tests |
| `./gradlew build` | Tests, then builds the jar (add `-PwithFrontend` to include the dashboard) |

For the dashboard, run `npm install` once and `npm run dev` in `frontend/` next to a running
backend, then open http://localhost:5173.

## A note on terms of service

Reading usage relies on unofficial interfaces of the providers' own CLIs, and running subscription
CLIs unattended is a grey area. Read each plan's current terms before relying on this, run tasks
only through the provider's own CLI, and never share accounts.
