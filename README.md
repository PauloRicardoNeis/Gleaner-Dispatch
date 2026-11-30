# Gleaner Dispatch

Spends the AI subscription quota you would otherwise waste. It watches how much of each plan's
usage window (Claude 5-hour and weekly limits, Codex limits, ...) you have used, forecasts what will
be left at the next reset, and hands leftover capacity to low-priority and evergreen tasks.

This is milestone 1, the **usage tracker**: the backend stores usage samples for every window in
`config/plans.yaml`, and a scheduler ticks every 15 minutes. Collectors that read usage
automatically, the forecast and the dispatcher come next.

## Run it

You need **Java 21** (a JDK, for example [Temurin 21](https://adoptium.net/temurin/releases/?version=21)).
Nothing else: the Gradle wrapper downloads Gradle and all libraries on the first run.

```bash
cd backend
./gradlew bootRun        # Windows: gradlew.bat bootRun
```

When the log says `Started GleanerDispatchApplication`, open:

- http://localhost:8080/swagger-ui.html to see and try every endpoint in the browser
- http://localhost:8080/api/status for every plan, its windows and the latest reading of each

Stop it with Ctrl+C. Data stays in `data/gleaner.db` (a SQLite file, not in Git).

Other commands, all from `backend/`:

| Command | What it does |
| --- | --- |
| `./gradlew test` | Runs the tests |
| `./gradlew build` | Tests, then builds `build/libs/gleaner-dispatch-0.1.0-SNAPSHOT.jar` |
| `java -jar build/libs/gleaner-dispatch-0.1.0-SNAPSHOT.jar` | Runs the built app without Gradle |

In IntelliJ IDEA: File → Open → pick the `backend` folder, then run `GleanerDispatchApplication`.

## Try it

Record a reading by hand (the Swagger page does the same with a form):

```bash
curl -X POST localhost:8080/api/usage/samples \
  -H 'Content-Type: application/json' \
  -d '{"windowId": "claude-max.five_hour", "usedPercent": 37, "resetsAt": "2026-11-30T09:00:00Z"}'
```

Then read it back:

```bash
curl localhost:8080/api/usage/windows/claude-max.five_hour/samples
```

| Endpoint | Purpose |
| --- | --- |
| `GET /api/status` | Plans, windows, latest sample per window, time of the last tick |
| `GET /api/usage/windows` | All windows from `config/plans.yaml` |
| `POST /api/usage/samples` | Record a sample (`windowId` and `usedPercent` required; `takenAt` defaults to now, `source` to `MANUAL`) |
| `GET /api/usage/windows/{id}/samples?since=...&limit=...` | Samples for one window, oldest first |
| `GET /api/events` | Last 100 events: ticks and collector failures |

The API listens on 127.0.0.1 only, since there is no login yet.

## Configure your plans

`config/plans.yaml` lists your plans and their windows. A window's id is `<plan id>.<kind>`, for
example `claude-max.five_hour`. Edit the file and restart; plans and windows are added or updated,
never deleted, so old samples stay valid. The plan names in it are guesses, so fix them to match
your real subscriptions.

Settings in `backend/src/main/resources/application.yaml` can be overridden with environment
variables: `GLEANER_PORT`, `GLEANER_CONFIG_DIR`, `GLEANER_DATA_DIR`.

## How the code is laid out

```
backend/src/main/java/com/gleanerdispatch/
├─ api/          REST controllers (JSON), error responses
├─ usage/        plans, windows, samples; reads config/plans.yaml on startup
├─ forecast/     leftover forecast (placeholder until milestone 2)
├─ backlog/      tasks, tiers, routes (milestone 3)
├─ dispatch/     picks tasks for spare capacity (placeholder until milestone 3)
├─ runner/
│  ├─ collectors/  one per provider; the UsageCollector interface is ready, implementations next
│  └─ executors/   one per CLI agent (milestone 4)
├─ scheduler/    MainLoop: every 15 minutes, collect → forecast → dispatch
└─ store/        all SQL, by hand with Spring's JdbcClient
backend/src/main/resources/db/migration/   database schema (Flyway)
config/          hand-edited YAML
data/            SQLite file and later run transcripts (not in Git)
```

The full design is in the [MVP spec](https://claude.ai/artifact/JFd5XPJo5btWr2RVFZx86N).

Stack: Java 21, Spring Boot 4.1, SQLite through plain JDBC, Flyway for the schema, springdoc for
the OpenAPI description (which the React frontend will generate its TypeScript client from).

## Next

1. Claude collector (OAuth usage endpoint) and Codex collector (`codex app-server` rate limits), so samples arrive every tick without typing them.
2. A `status` command and a usage-over-time page.
3. Milestone 2: the forecast.
