# How dispatch works

At the end of every scheduler tick the dispatcher answers one question: **which ready tasks
fit into the quota that would otherwise go to waste, and on which executor?**

By default it only writes the answer down (dry-run). Nothing is started until you switch it
to live mode and a runner is connected.

The code is in `backend/src/main/java/com/gleanerdispatch/dispatch/`. The two sets of rules,
`PlanBudgetRule` and `DispatchDecider`, have no database or Spring in them, so you can read
and test them on their own. `DispatchService` collects their inputs and stores the result.

## One pass, step by step

1. **Paused?** If "pause everything" is on, the pass stops here and stores one `idle` row.
2. **Budget per plan** (`PlanBudgetRule`), from the latest forecasts. See below.
3. **Candidates**: the ready tasks in dispatch order, from the backlog (see
   [tasks.md](tasks.md), "Dispatch order"). No ready task: one `idle` row.
4. **Decide** (`DispatchDecider`). See below.
5. **Act**. Dry-run: nothing. Live: each picked task goes to the `RunLauncher`.
6. **Record**. Every task that was looked at gets a row in the `dispatch_decision` table.
   The event log gets a line only when something changed.

## The budget of a plan

A task's `estimate.cost_percent` is a share of the plan's **longest** window (the weekly one).
So the budget is measured in that window, and the shorter windows act as gates:

```
budget = spendable percent of the longest window's latest forecast
         but 0 unless every shorter window is open
```

A shorter window is **open** when its latest forecast

- has status `ok` (not `cold_start`, not `stale`),
- is not inside the plan's protected hours, and
- has at least `short-window-min-spendable` percent spendable (default 10, percent of that
  short window).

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
4. is on a plan whose budget still covers the task's estimated cost.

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
| `live` | It is handed to the `RunLauncher`. | `launched`, or `skipped` with the launcher's reason if nothing started |

`RunLauncher` is the door to the runner: `isPlanBusy(planId)` and `launch(task, executor)`.
Until a runner provides one, a fallback is used that is never busy and refuses every launch,
so live mode without a runner records `skipped: runner not connected` and starts nothing.

### What you see

The `dispatch_decision` table gets rows on every tick: one per candidate task, or a single
`idle` row. Each row has the mode, the task, the executor and plan (when one was picked), the
decision, the reason, the plan's budget just before the task, and the task's estimate.
Rows older than `keep-decisions` (default 14 days) are deleted.

The event log (type `dispatch`) is quieter. A line is written only when the set of picked
task and executor pairs differs from the tick before:

```
would run 'Write tests for billing' on claude-code-local (est. 6%, spendable 9%)
would run nothing now: no ready task fits the spendable amount
```

In live mode a run that really started always gets a line (`launched '...' on ...`), and a
refused launch gets `could not start '...' on ...: <reason>` once, not on every tick.

## The pause switch

- **Pause everything**: the dispatcher skips its whole pass.
- **Pause one plan**: executors on that plan get no tasks; other plans go on.

A pause only stops new work from being handed out. It is stored in the `pause` table, so it
is still on after a restart. Pausing and resuming write `pause` and `resume` events.
"Resume everything" lifts only the "pause everything" switch; a plan you paused on its own
stays paused until you resume that plan.

## API

| Call | What it does |
|---|---|
| `GET /api/dispatch` | Mode, the global pause, every plan (paused, busy, budget, windows with forecasts) and the latest pass's decisions |
| `POST /api/dispatch/pause` | Body `{"planId": "claude-max", "reason": "release week"}`; both fields optional. No `planId` (or no body) pauses everything. |
| `POST /api/dispatch/resume` | Same body; `reason` is ignored |
| `GET /api/dispatch/decisions?since=&limit=` | Past decisions, newest first. `since` is an ISO-8601 time; `limit` defaults to 200 (max 5000). |

Pause and resume answer with the same body as `GET /api/dispatch`. An unknown plan id gives
404.

## Settings

In `backend/src/main/resources/application.yaml`:

```yaml
gleaner:
  dispatch:
    mode: dry-run                   # dry-run | live
    short-window-min-spendable: 10  # percent a shorter window must have spendable
    keep-decisions: P14D            # how long decision rows are kept
```
