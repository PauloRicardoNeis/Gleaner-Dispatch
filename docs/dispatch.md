# How dispatch works

At the end of every scheduler tick the dispatcher answers one question: **which ready tasks
fit into the quota that would otherwise go to waste, and on which executor?**

By default it only writes the answer down (dry-run). In live mode it starts the picked tasks
on the runner, which launches real agents that spend real quota. Read "Switching to live mode"
below before you turn it on.

The code is in `backend/src/main/java/com/gleanerdispatch/dispatch/`. The two sets of rules,
`PlanBudgetRule` and `DispatchDecider`, have no database or Spring in them, so you can read
and test them on their own. `DispatchService` collects their inputs and stores the result.

## One pass, step by step

1. **Paused?** If "pause everything" is on, the pass stops here and stores one `idle` row.
2. **Budget per plan** (`PlanBudgetRule`), from the latest forecasts. See below.
3. **Candidates**: the ready tasks in dispatch order, from the backlog (see
   [tasks.md](tasks.md), "Dispatch order"). No ready task: one `idle` row.
4. **Estimate** what each candidate costs (`EstimateService`): your guess from the task file,
   refined from past runs. See "Estimates learned from runs".
5. **Decide** (`DispatchDecider`). See below.
6. **Act**. Dry-run: nothing. Live: each picked task goes to the `RunLauncher`, which starts a
   run (`RunService.start`).
7. **Record**. Every task that was looked at gets a row in the `dispatch_decision` table.
   The event log gets a line only when something changed.

## The budget of a plan

A task's estimated cost is a share of the plan's **longest** window (the weekly one).
So the budget is measured in that window, and the shorter windows act as gates:

```
budget = spendable percent of the longest window's latest forecast
         but 0 inside the plan's protected last hours of that window
         and 0 unless every shorter window is open
```

A shorter window is **open** when its latest forecast

- has status `ok` (not `cold_start`, not `stale`), and
- has at least `short-window-min-spendable` percent spendable (default 10, percent of that
  short window).

**Protected hours belong to the longest window only.** `protected-hours: 6` means "nothing in
the last 6 hours of the week". It is never applied to a shorter window: a 5-hour window is
always within 6 hours of its reset, so it would be closed for good and the plan could never
spend. A window whose length is unknown is never protected either.

The budget is 0 when any window of the plan, long or short, has no forecast, a `cold_start` or
`stale` one, or one that is older than `gleaner.forecast.stale-after-ticks` ticks.

Why a gate and not "the smaller number wins": 10% of a 5-hour window is far less quota than
10% of a week, so the two numbers cannot be compared. The gate only asks "is the short window
clearly not about to run out?".

Two edge cases:

- A window whose length is unknown (no `length-minutes` in `plans.yaml`) counts as short.
- If no window of the plan has a known length, all of them are gates and the budget is the
  smallest spendable amount among them.

`GET /api/dispatch` shows each plan's budget, the sentence that explains it, and every
window with its forecast and whether it is open.

## Picking tasks

Tasks are taken in the order the backlog gives them (tier, deadline, rank, age). For each
task the dispatcher walks the task's route and takes the **first executor** that

1. can do the task's kind (`skills` in `routes.yaml`),
2. is on a plan that is not paused,
3. is on a plan that is not busy, and
4. is on a plan whose budget still covers the task's estimated cost (see "Estimates learned
   from runs").

Then the estimate is subtracted from that plan's budget for the rest of the pass, so two
tasks can never claim the same spare capacity.

A task that fits on no executor is skipped, and the reason lists what stopped each executor,
for example `claude-code-local: plan claude-max has 3% spendable, the task needs 6%`. The
tasks after it are still looked at: a smaller one may fit.

**One run per plan at a time.** A plan is busy while the runner has a run on it. A plan that
was given a task in this pass is also busy for the rest of the pass. This holds in dry-run
too, so the dry-run log shows exactly what live mode would have started.

### The example from the spec

Friday 18:00, Claude has 9% spendable. Ready: "Write tests for repo X" (6%), a big refactor
(12%) and an evergreen review (3%).

- This tick: the 6% task is picked (9% is enough). The refactor is skipped: 3% is left, it
  needs 12%. The review would fit into the 3%, but the plan already has its one task.
- A later tick, after the first run: the forecast now says 3% is spendable. The review is
  picked. Everything else waits.

There is no separate "the owner is busy" rule. If you start using a plan heavily, its usage
rises, the next forecast shrinks the spendable amount, and the budget shrinks with it.

## Dry-run and live

`gleaner.dispatch.mode` in `application.yaml`:

| Mode | What happens to a picked task | Decision stored |
|---|---|---|
| `dry-run` (default) | Nothing. Its status stays `ready`. | `would_run` |
| `live` | It is handed to the `RunLauncher`, which starts a run. | `launched`, or `skipped` with the reason if nothing started |

`RunLauncher` is the door to the runner: `isPlanBusy(planId)` and `launch(task, executor)`,
which returns the id of the run it started.
The app's launcher is `RunnerRunLauncher`. It asks `RunService.hasActiveRun` and calls
`RunService.start`, which marks the task `running`, stores the run and hands the job to the
runner (see [runner.md](runner.md)). A launch is refused, and recorded as `skipped` with the
reason, when the plan already has an active run (for example one you started with `run-now`),
when the task is no longer `ready`, or when the plan was paused while the tick was deciding.

(If the app ever had no launcher bean, a fallback would take over that is never busy and
refuses every launch with `runner not connected`. It is a safety net, not a mode.)

### Switching to live mode

1. Run in dry-run for a while and read the `would run ...` lines in the event log. They show
   exactly what live mode would have started.
2. Check `config/plans.yaml` (plan names, windows, caution) and that `GET /api/dispatch` shows
   sensible budgets. A plan spends nothing until every window has a trusted forecast, which
   takes at least 24 hours of readings.
3. Try one task by hand first: `POST /api/tasks/{id}/run-now`. Look at the run, its transcript
   and the branch it leaves. That proves the Claude Code sign-in, the allowed tools and the
   repository work on this computer.
4. Keep every task you are not sure about at `enabled: false` or `needs_review`.
5. Switch to live on the dashboard's Settings page (**Dispatch mode**, "Switch to live…"; it
   asks first), or with `POST /api/dispatch/mode` and the body `{"mode": "live"}`. The switch
   counts from the next tick on, with no restart.
6. The way back is the pause switch: "pause everything" stops new work **and** the runs that
   are going. Switching back to dry run (same page, or `{"mode": "dry-run"}`) only stops new
   runs from starting; runs that are going carry on.

### Where the mode is kept

`gleaner.dispatch.mode` in `application.yaml` (or `--gleaner.dispatch.mode=live`, or
`GLEANER_DISPATCH_MODE=live`) is the mode the app **starts in**: dry run unless you set it. The
first time you switch on the Settings page, your choice is stored in the database (the `setting`
table, key `dispatch.mode`) and wins from then on, also after a restart and over what
`application.yaml` says. `ModeSwitch` reads it at the start of every dispatcher pass. Each real
switch writes a `mode` event that says who made it. To go back to "whatever application.yaml
says", delete that row: `DELETE FROM setting WHERE key = 'dispatch.mode'`.

### What you see

The `dispatch_decision` table gets rows on every tick: one per candidate task, or a single
`idle` row. Each row has the mode, the task, the executor and plan (when one was picked), the
decision, the reason, the plan's budget just before the task, and the task's estimate. A
`launched` row also has the id of the run it started (`runId`).

Each run also records how it was started, in `trigger`: `DISPATCHED` (the dispatcher picked
it) or `RUN_NOW` (you started it by hand). Together they make a run's "why now" exact, with
nothing guessed from times:

- `RUN_NOW`: "started by hand".
- `DISPATCHED`: the dashboard asks `GET /api/dispatch/decisions?runId=<id>` and shows that
  decision's reason; if the decision is older than `keep-decisions`, it says so.
- No `trigger`: the run is older than migration V7, which added both columns, and the
  dashboard says it was not recorded.
Rows older than `keep-decisions` (default 14 days) are deleted.

The event log (type `dispatch`) is quieter. A line is written only when the set of picked
task and executor pairs differs from the tick before:

```
would run 'Write tests for billing' on claude-code-local (est. 6%, spendable 9%)
would run nothing now: no ready task fits the spendable amount
```

In live mode a run that really started always gets a line (`launched '...' on ...`), and a
refused launch gets `could not start '...' on ...: <reason>` once, not on every tick. The run
itself writes `run_started` and `run_finished`, see [runner.md](runner.md).

## Estimates learned from runs

`estimate.cost_percent` in a task file is your guess. It is never changed. The dispatcher uses
an estimate that starts as that guess and moves towards what runs really cost:

- Every finished run stores its **actual cost**: how far the plan's longest window rose between
  the reading right before the run and the reading right after it (`actualCostPercent` on the
  run). No cost is stored when it could not be measured, see [runner.md](runner.md).
- An **evergreen template** learns from its own successful runs.
- A **one-off task** has no runs of its own, so it learns from successful runs of other one-off
  tasks of the same kind on the same route.
- Fewer than `estimate-min-runs` (3) such runs: your guess is used as it is.
- Otherwise your guess counts as 3 runs in the average:

  ```
  estimate = (3 x your guess + n x average actual cost) / (3 + n)      n = runs counted, at most the latest 20
  ```

  Guess 6%, three runs that cost 2% on average: (18 + 6) / 6 = 4%.

When past runs moved the estimate, the decision's reason ends with it, for example
`first executor in route 'code-default'; estimate 4%: your guess of 6% blended with 3 past
run(s) of code tasks on route code-default averaging 2%`. The decision's `estimatePercent`,
the run's `estimatePercent` and the 1.5x stop all use this number.
`GET /api/tasks/{id}/estimate` and `GET /api/estimates` show it for any task.

Things to know: the meter cannot tell your own use from the run's, so whatever you used on the
plan while a run was going is counted into its cost, and learned estimates err on the high
side. One-off tasks of one kind can differ a lot in size; the average is only a starting point.

## The pause switch

- **Pause everything**: the dispatcher skips its whole pass, and **every active run is
  cancelled**.
- **Pause one plan**: executors on that plan get no tasks, and **the run that is active on
  that plan is cancelled**; other plans go on.

A pause is a kill switch: it stops new work and work that is already going. A run cancelled by
a pause ends as `cancelled` with the message `Cancelled: plan claude-max was paused. ...`, and
its task goes back to **`ready`**, not `failed`: nothing is wrong with it, and it is picked up
again after the pause is lifted. (For an evergreen template the interrupted run does not count
as a run, so it does not wait `every` first.) The work the agent had done so far is kept in the
run's worktree, as after any cancel.

This is different from cancelling one run yourself (`POST /api/runs/{id}/cancel`): that leaves
the task `failed` until you `resume` it, so it is not started again on the next tick.

`run-now` is your own explicit order and is not blocked by a pause; pausing again stops such a
run too.

A pause is stored in the `pause` table, so it is still on after a restart. Pausing and resuming
write `pause` and `resume` events; the `pause` event says how many runs were stopped
(`paused plan claude-max: release week; stopped 1 active run(s)`), and each stopped run writes
its own `run_finished` event.
"Resume everything" lifts only the "pause everything" switch; a plan you paused on its own
stays paused until you resume that plan.

## API

| Call | What it does |
|---|---|
| `GET /api/dispatch` | Mode, the global pause, every plan (paused, busy, budget, windows with forecasts) and the latest pass's decisions |
| `POST /api/dispatch/pause` | Body `{"planId": "claude-max", "reason": "release week"}`; both fields optional. No `planId` (or no body) pauses everything. |
| `POST /api/dispatch/resume` | Same body; `reason` is ignored |
| `POST /api/dispatch/mode` | Body `{"mode": "live"}` or `{"mode": "dry-run"}`. Switches the mode from the next pass on and stores the choice (see "Where the mode is kept"). 400 for any other word. |
| `GET /api/dispatch/decisions?since=&runId=&limit=` | Past decisions, newest first. `since` is an ISO-8601 time; `runId` keeps only the decision that started that run (one row or none); `limit` defaults to 200 (max 5000). |
| `GET /api/tasks/{id}/estimate` | The estimate the dispatcher uses for one task: `percent`, `manualPercent`, `learned`, `runsCounted`, `averageActualPercent`, `basis`, `source` |
| `GET /api/estimates` | The same for every task that is not removed |

Pause, resume and the mode switch answer with the same body as `GET /api/dispatch`. An unknown plan id gives
404. A parameter that breaks a rule gives 400 with a `detail` that names it, for example
`limit must be at most 5000`.

## Settings

In `backend/src/main/resources/application.yaml`:

```yaml
gleaner:
  dispatch:
    mode: dry-run                   # dry-run | live
    short-window-min-spendable: 10  # percent a shorter window must have spendable
    keep-decisions: P14D            # how long decision rows are kept
    overrun-check-interval: PT2M    # how often a plan with an active run is read
    overrun-factor: 1.5             # stop a run when usage rose by more than this x its estimate
    estimate-min-runs: 3            # measured runs needed before they change an estimate
    max-spawned-tasks: 5            # follow-up tasks one run of a template may file
```

The overrun stop is explained in [runner.md](runner.md), spawned tasks in [tasks.md](tasks.md).
