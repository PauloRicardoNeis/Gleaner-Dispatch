# The `gleaner` command line

`gleaner` is a small client for the running backend. Every command is one or two HTTP calls to
the local API (`http://127.0.0.1:8080`); it never opens the database. It lives in the same jar as
the backend (`backend/src/main/java/com/gleanerdispatch/cli/`) but does not start Spring, so a
command answers in about a second.

## Set up

Build once, start the backend, then use the wrapper script in the repo root:

```bash
cd backend && ./gradlew build     # builds backend/build/libs/gleaner-dispatch-0.1.0-SNAPSHOT.jar
./gradlew bootRun                 # or, from the repo root: ./gleaner serve
```

```bash
./gleaner status                  # Windows: .\gleaner.cmd status
```

The scripts run `java -jar <the built jar> <your arguments>` with the first Java 21 or newer they
find: `GLEANER_JAVA_HOME`, `JAVA_HOME`, the `PATH` (and on Windows `%USERPROFILE%\.jdks` and the
JDK folders under Program Files, see [service.md](service.md)). An older Java is skipped. If the
jar or a Java 21 is missing they say so. To type `gleaner` from anywhere, link the script into a folder on your `PATH`
(`ln -s "$PWD/gleaner" ~/bin/gleaner`).

`./gleaner` with no command, or `./gleaner serve`, starts the backend itself.

### Which backend it talks to

1. `--url http://host:port` on the command, else
2. the `GLEANER_URL` environment variable, else
3. `http://127.0.0.1:` plus `GLEANER_PORT` (8080 when that is not set, the same variable the backend reads).

### For every command

| Option | Meaning |
| --- | --- |
| `--json` | Print the backend's answer as JSON, unchanged, instead of text. For scripts. |
| `--url <address>` | Where the backend listens. |
| `--help`, `-h` | Explain the command. `gleaner help <command>` does the same. |

Times are shown in your computer's time zone, to the minute. Durations read `3 h 12 min`, `2 d 4 h`,
`45 s`. Words such as status and tier are in lower case, the way you type them in task files.
There are no colours.

### Exit codes

| Code | Meaning |
| --- | --- |
| 0 | It worked. |
| 1 | The backend is not running, or it refused. The reason is printed on one line. |
| 2 | The command was typed wrongly. The usage is printed. |

```
$ ./gleaner status
Gleaner Dispatch is not running at http://127.0.0.1:8080. Start it with: cd backend && ./gradlew bootRun

$ ./gleaner approve fix-the-flaky-login-test
Cannot approve task 'fix-the-flaky-login-test': it is ready (must be needs_review).

$ ./gleaner rank fix-the-flaky-login-test
Something is missing.
Usage: gleaner rank <id> <n>
```

## Usage and forecast

### `status`

Every plan and window: how much is used, the time to the reset, how old the latest reading is and
where it came from, the forecast leftover at the reset (pessimistic / middle / optimistic, see
[forecast.md](forecast.md)), how much may be spent now, and whether the forecast can be trusted
(`ok`, `cold start`, `stale`, with `protected hours` added when the plan's protected hours block
spending). Above the table: the time of the last scheduler tick and, once the backend has a
dispatcher, its mode and pause state.

```
$ ./gleaner status
Gleaner Dispatch at http://127.0.0.1:8080
Last tick: 2026-11-30 12:57 (3 min ago)
Dispatch:  mode auto, not paused

PLAN          WINDOW                  USED   RESETS IN   READING                 LEFTOVER P10/P50/P90  SPENDABLE  FORECAST
Claude Max    claude-max.five_hour    37%    3 h 12 min  5 min ago, oauth_usage  12% / 30.4% / 45%     8%         ok
Claude Max    claude-max.seven_day    61.5%  2 d 6 h     3 h ago, manual         -                     0%         cold start, protected hours
ChatGPT Plus  chatgpt-plus.five_hour  -      -           no reading              -                     -          none yet
```

Calls `GET /api/status` and `GET /api/dispatch`. The `Dispatch:` line lists whatever simple fields
the dispatcher reports and is left out when the backend has no dispatcher. `--json` prints the
answer of `GET /api/status` only.

### `sample <windowId> <usedPercent> [--resets-at <time>] [--note <text>]`

Record a reading by hand, for example from the provider's usage screen. `--resets-at` takes
`2026-11-30T09:00:00Z`, the same with an offset (`+01:00`), or `2026-11-30T10:00`, which is local time.

```
$ ./gleaner sample claude-max.five_hour 37 --resets-at 2026-11-30T09:00:00Z
Recorded claude-max.five_hour at 37% used, resets 2026-11-30 09:00 (in 3 h 32 min).

$ ./gleaner sample nope.window 10
Unknown usage window 'nope.window'. Windows are defined in config/plans.yaml.
```

Calls `POST /api/usage/samples`.

### `events [--limit <n>]`

The event log: ticks, collector failures and recoveries, config errors. Oldest first, so the newest
is at the bottom. Shows the newest 20 unless `--limit` says otherwise; the backend offers its last 100.

```
$ ./gleaner events --limit 2
TIME              TYPE            MESSAGE
2026-11-30 12:30  source_failure  claude oauth-usage: HTTP 401
2026-11-30 12:45  tick            2 collector(s), 1 sample(s) stored, 0 failure(s)
```

Calls `GET /api/events`.

### `collectors`

How each usage source is doing (see [collectors.md](collectors.md)).

```
$ ./gleaner collectors
COLLECTOR  SOURCE        STATE   LAST GOOD   BROKEN SINCE      FAILED  LAST ERROR
claude     oauth-usage   ok      15 min ago  -                 -       -
codex      app-server    broken  -           2026-11-30 09:00  16      timed out after 20 s
codex      session-logs  absent  -           -                 -       -
```

Calls `GET /api/collectors`.

## Backlog

See [tasks.md](tasks.md) for what the fields mean.

### `tasks [--status <status>] [--tier <tier>]`

The backlog in dispatch order. Status is one of `needs_review`, `ready`, `running`, `done`, `failed`,
`cancelled`, `paused`, `removed`; tier is `scheduled`, `backlog` or `evergreen`. Without `--status`
you get everything except removed tasks. A task with `enabled: false` in its file shows `(disabled)`.

```
$ ./gleaner tasks
ID                        STATUS        TIER       RANK  KIND  COST  ROUTE         TITLE
fix-the-flaky-login-test  needs_review  backlog    30    code  4%    code-default  Fix the flaky login test
weekly-coverage-review    ready         evergreen  100   chat  5%    chat-default  Weekly coverage review

$ ./gleaner tasks --status needs_review
ID                        STATUS        TIER     RANK  KIND  COST  ROUTE         TITLE
fix-the-flaky-login-test  needs_review  backlog  30    code  4%    code-default  Fix the flaky login test
```

Calls `GET /api/tasks?status=&tier=`.

### `task <id>`

Everything about one task. Fields without a value are left out.

```
$ ./gleaner task fix-the-flaky-login-test
Id:           fix-the-flaky-login-test
Title:        Fix the flaky login test
Tier:         backlog
Rank:         5
Kind:         code
Prompt:       Find out why LoginTest fails one run in ten.
Workspace:
  Repo:        /home/paulo/code/my-app
  Base branch: main
Delivery:     pull_request
Estimate:
  Cost percent: 4
  Max minutes:  30
Route id:     code-default
Needs review: yes
Enabled:      yes
Source:       api
File:         fix-the-flaky-login-test.yaml
Status:       ready
Created at:   2026-11-30 05:27 (just now)
Updated at:   2026-11-30 05:27 (just now)
```

Calls `GET /api/tasks/{id}`.

### `add-task`

```
gleaner add-task --title <text> --kind code|chat (--prompt <text> | --prompt-file <file>) [options]
```

Files a task: the backend writes `config/tasks/<id>.yaml`. The task waits for `approve` unless you
add `--no-review`.

| Option | Meaning |
| --- | --- |
| `--title <text>` | Required. One line for lists. |
| `--kind code\|chat` | Required. |
| `--prompt <text>` or `--prompt-file <file>` | Required, one of the two. The instructions for the agent. |
| `--id <slug>` | Task id; made from the title when left out. |
| `--tier <tier>` | `scheduled`, `backlog` (default) or `evergreen`. |
| `--rank <n>` | Lower runs first within the tier (default 100). |
| `--repo <path>` | The repository to work in. Required for code tasks. |
| `--base-branch <name>` | Branch new work starts from (default `main`). Needs `--repo`. |
| `--delivery <how>` | `branch`, `commit`, `pull_request`, `cloud_agent` or `file`. |
| `--cost <n>` | Your guess of one run's cost, in percent of a weekly window (default 5). |
| `--max-minutes <n>` | Time limit for one run (default 30). |
| `--route <id>` | Which executors may take it. |
| `--every <interval>` | Evergreen only: the shortest time between runs, such as `7d` or `12h`. |
| `--deadline <when>` | `2026-12-15` (00:00 UTC that day) or `2026-12-15T18:00:00Z`. |
| `--no-review` | Ready at once. |

```
$ ./gleaner add-task --title "Fix the flaky login test" --kind code \
    --prompt "Find out why LoginTest fails one run in ten." \
    --repo ~/code/my-app --rank 30 --cost 4 --delivery pull_request
Added task fix-the-flaky-login-test (needs_review). Approve it with: gleaner approve fix-the-flaky-login-test

$ ./gleaner add-task --title "Weekly coverage review" --kind chat --tier evergreen --every 7d \
    --prompt-file prompts/coverage.txt --no-review
Added task weekly-coverage-review (ready).
```

Calls `POST /api/tasks`. Only the options you typed are sent; the backend fills in the defaults
and checks the rest (an unknown route, a code task without `--repo`, a taken id).

### `edit-task <id> [options]`

Changes a task. Only the options you type are sent, so everything else stays as it is. The
options are those of `add-task` except `--id`, plus:

| Option | Meaning |
| --- | --- |
| `--enable`, `--disable` | Let the dispatcher run the task, or keep it listed but never run (`enabled: false`). |
| `--review`, `--no-review` | Whether the task starts as `needs_review`. Its current status stays; use `approve` for a waiting task. |
| `--clear <fields>` | Take fields back to their default, comma-separated: `rank`, `base-branch`, `delivery`, `cost`, `max-minutes`, `route`, `deadline`, `every`. |

```
$ ./gleaner edit-task fix-the-flaky-login-test --title "Fix the login test" --base-branch develop --clear deadline
Changed task fix-the-flaky-login-test.

$ ./gleaner edit-task fix-the-flaky-login-test
edit-task needs at least one option: what to change
Usage: gleaner edit-task <id> [options]
```

Calls `PATCH /api/tasks/{id}` with only the fields given; `--clear` sends them as `null`. The
backend rewrites the task's file (all of it, without its comments, unless only the rank changed)
and refuses a task that is running. See "Editing a task" in [tasks.md](tasks.md).

### `approve <id>`, `cancel <id>`, `pause-task <id>`, `resume-task <id>`

The owner's buttons. `approve` moves `needs_review` to `ready`; `cancel` takes the task out for
good; `pause-task` sets a `ready` task aside; `resume-task` puts a `paused` or `failed` task back.

```
$ ./gleaner approve fix-the-flaky-login-test
Task fix-the-flaky-login-test is now ready.

$ ./gleaner pause-task fix-the-flaky-login-test
Task fix-the-flaky-login-test is now paused.

$ ./gleaner resume-task fix-the-flaky-login-test
Task fix-the-flaky-login-test is now ready.

$ ./gleaner cancel fix-the-flaky-login-test
Task fix-the-flaky-login-test is now cancelled.
```

Call `POST /api/tasks/{id}/approve`, `/cancel`, `/pause`, `/resume`.

### `rank <id> <n>`

Changes a task's rank; lower runs first within its tier. The backend rewrites the `rank:` line of
the task's file.

```
$ ./gleaner rank fix-the-flaky-login-test 5
Task fix-the-flaky-login-test now has rank 5.
```

Calls `PATCH /api/tasks/{id}` with `{"rank": 5}`, the shortest edit (see `edit-task`).

## Dispatch and runs

These commands talk to the dispatcher and the run log. Their answers are printed as they come:
every field the backend sends becomes a labelled line or a table column, so the output below is
an illustration and the field names follow the backend. Against a backend that does not have
these endpoints yet, each command says so and exits with 1:

```
$ ./gleaner runs
This backend version does not have that feature yet (GET /api/runs).
```

### `pause [planId] [--reason <text>]` and `resume [planId]`

Stop starting new runs, for every plan or for one, and start again. Runs in progress are not touched.

```
$ ./gleaner pause claude-max --reason "big week, keep the quota for me"
Dispatch is paused for plan claude-max. Undo with: gleaner resume claude-max

$ ./gleaner resume claude-max
Dispatch is running again for plan claude-max.

$ ./gleaner pause
Dispatch is paused. Nothing new starts until: gleaner resume
```

Call `POST /api/dispatch/pause` with `{"planId": "...", "reason": "..."}` and
`POST /api/dispatch/resume` with `{"planId": "..."}`; fields you did not give are left out. If the
backend answers with a body, its fields are printed under the confirmation line.

Not to be confused with `pause-task` and `resume-task`, which set one task aside.

### `dispatch [--limit <n>]`

The dispatcher's state and its latest decisions (10 unless `--limit` says otherwise).

```
$ ./gleaner dispatch
Dispatch
  Mode:         auto
  Paused:       no
  Paused plans: none

Latest decisions
  AT                TASK ID        EXECUTOR ID        DECISION  REASON
  2026-11-30 12:57  tests-billing  claude-code-local  started   8% spendable, task costs 6%
  2026-11-30 12:42  coverage       -                  skipped   no executor with room
```

Calls `GET /api/dispatch` and `GET /api/dispatch/decisions?limit=`. With `--json` the two answers
are printed as one object: `{"dispatch": ..., "decisions": ...}`.

### `runs [--limit <n>]` and `run <id>`

The latest runs (20 unless `--limit` says otherwise), and everything about one run.

```
$ ./gleaner runs --limit 2
ID  TASK ID        STATUS     EXECUTOR ID        STARTED AT        FINISHED AT
7   tests-billing  running    claude-code-local  2026-11-30 12:57  -
6   coverage       succeeded  claude-code-local  2026-11-30 10:00  2026-11-30 10:20

Everything about one run: gleaner run <id>

$ ./gleaner run 7
Id:         7
Task id:    tests-billing
Status:     failed
Started at: 2026-11-30 12:00 (1 h ago)
Duration:   12 min
Exit code:  1
Error:      tests did not compile
Delivery:
  Branch: gleaner/tests-billing
```

Call `GET /api/runs?limit=` and `GET /api/runs/{id}`. The `runs` table shows the well-known columns
(id, task, status, executor, start and end time, cost) when the backend sends at least two of them,
and every field otherwise; `run <id>` and `--json` always show everything.

### `run-now <taskId> [--executor <id>]`

Run a task now instead of waiting for leftover quota, optionally on a named executor.

```
$ ./gleaner run-now tests-billing --executor claude-code-local
Asked for a run of task tests-billing now.
  Run id: 8
  Status: running
```

Calls `POST /api/tasks/{id}/run-now` with `{"executorId": "..."}` (or `{}`).

### `cancel-run <id>`

Stop a run that is in progress.

```
$ ./gleaner cancel-run 7
Asked to cancel run 7.
  Id:     7
  Status: cancelled
```

Calls `POST /api/runs/{id}/cancel`.

## Help

```
$ ./gleaner help            # every command on one screen
$ ./gleaner help add-task   # one command in detail; the same as: ./gleaner add-task --help
```

A command that does not exist prints the same screen and exits with 2.
