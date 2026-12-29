# How the forecast works

On every scheduler tick the backend answers one question per usage window: **when this window
resets, how much of it will be left unused, and how much of that may the app spend now?**

The code is in `backend/src/main/java/com/gleanerdispatch/forecast/`. Each step below is one
small class with no database or Spring in it, so you can read and test it on its own.
All amounts are percent of the window.

## The steps

1. **Cut the readings into cycles** (`Cycles`). A cycle is the stretch between two resets.
   A new cycle starts when the known reset time has passed, when the reported reset time jumps
   (by more than `reset-shift-tolerance`), or when used percent drops by more than
   `reset-drop-percent` points. Burn is only ever measured inside a cycle.

2. **Measure burn between readings** (`Cycle.burnSpans`, `BurnSpan`). Each pair of consecutive
   readings in a cycle gives "X percent was spent between 14:00 and 14:15". A small dip counts
   as zero.

   **The app's own runs are left out** (`OwnRuns`, called from `ForecastService.excludeOwnRuns`).
   The baseline should describe your normal burn. If runs the app dispatched were learned too,
   every run would make the plan look busier and the app would talk itself out of spending. So
   every span that overlaps one of the app's runs on the same plan is dropped, whole: its burn
   and its time both leave the baseline, and that stretch counts as "not observed" instead of
   "observed as quiet". Little is lost, because a reading is taken right before a run starts
   and right after it ends, so the dropped spans fit the run closely.

3. **Learn the normal burn per hour of the week** (`BurnBaseline`). There are 168 buckets,
   Monday 00:00 to Sunday 23:00, in the time zone from `gleaner.forecast.zone`. Each burn span
   is spread evenly over the clock hours it touches. A bucket's rate is all burn seen in it
   divided by all time observed in it. A bucket with under one hour of observation uses the
   overall average of the window's history instead.

4. **Project to the reset** (`LeftoverProjector`).

   ```
   leftover = 100 - used now - expected burn from now to the reset
   ```

   The expected burn walks hour by hour from now to the reset, adding each hour's bucket rate.

5. **Turn that into a range** (also `LeftoverProjector`). The question is "how wrong has the
   baseline been before, over a stretch this long?". With 54 hours left, a 54-hour frame slides
   over the history one hour at a time. For each position: error = what was really burned in
   the frame minus what the baseline predicts for it. The 90th-percentile error added to the
   expected burn gives a pessimistic burn, and so the 10th-percentile leftover (`leftover_p10`:
   9 times out of 10 the real leftover should be at least this). The same goes for p50 and p90,
   and for the plan's own caution percentile.

   - The range narrows toward the reset because shorter frames collect less error. At the
     reset it collapses onto `100 - used`.
   - If the history is shorter than twice the time left, the frame is cut to half the history
     and its errors are scaled up in proportion. That errs on the wide, careful side.
   - Frames with holes (a missed tick, the gap at a reset) count if at least 80% is covered.
   - Every leftover is clamped to between 0 and `100 - used`.

6. **Apply the plan's caution** (`SpendableRule`, settings from `caution:` in `config/plans.yaml`;
   the dashboard's Settings page changes them, see "Changing a plan's caution").

   ```
   reserve(t)   = floor + (start reserve - floor) x hours to reset / window hours
   spendable(t) = max(0, leftover at the caution percentile - reserve(t))
   ```

   Inside the plan's `protected-hours` before a reset, spendable is 0. **This applies to the
   plan's longest window only** (`SpendableRule.forWindow`): `protected-hours: 6` means "not in
   the last 6 hours of the week". A shorter window is never protected, because a 5-hour window
   is always within 6 hours of its reset and would never open. A window with unknown length is
   never protected. If no window of the plan has a known length, nothing is protected.

`ForecastCalculator` runs steps 3 to 6 and adds the safety rules below. `ForecastService`
loads the readings, stores the result in the `forecast` table, and scores old forecasts.

## Changing a plan's caution

The four settings can be changed in `config/plans.yaml` by hand (read on the next start), or
while the app runs: on the dashboard's Settings page (**Plans and caution**, Edit), or with

```bash
curl -X PATCH localhost:8080/api/plans/claude-max -H 'Content-Type: application/json' \
  -d '{"caution": {"startReserve": 15, "floor": 5}}'
```

The body holds only what is to change: `name`, `monthlyCost`, `currency`, and under `caution`
any of `percentile`, `startReserve`, `floor` (0 to 100) and `protectedHours` (0 or more). The
new values are written into `plans.yaml` in place (comments and the rest of the file stay as
they are), the forecasts are worked out again at once, and a `settings` event says what changed
and who changed it. A plan's id, provider and windows are changed in the file only. 400 for a
value that is not allowed, 404 for an unknown plan, 409 when `plans.yaml` has a mistake or the
plan is written in a way that cannot be changed safely; nothing is written then.

## When nothing is spendable

| Situation | `status` | What happens |
|---|---|---|
| Too little history: the sample pairs cover less than `min-history` (24 h) or there are fewer than `min-pairs` (12) | `COLD_START` | Spendable is 0. A rough range is still shown if there is any history. |
| Latest reading older than `stale-after-ticks` (2) scheduler ticks, or the window has reset since the latest reading | `STALE` | Spendable is 0. |
| Inside the protected last hours of the plan's longest window | `OK`, `inProtectedHours: true` | Spendable is 0. Other windows never have `inProtectedHours: true`. |
| Next reset time not reported and not inferable | no forecast row | The plan's spendable amount is 0. |

The `basis` field of every forecast says in one sentence what the numbers rest on, or why
nothing is spendable.

If the provider stops reporting the reset time, it is inferred: the last reported reset plus
whole window lengths until it lies ahead. That is exact for windows on a fixed schedule and
only a best guess for rolling ones; the basis then ends with "reset time inferred from the
window length".

## Per plan: the tightest window wins

`ForecastService.spendablePercent(planId)` is the smallest spendable amount across the plan's
windows. It is 0 if any window of the plan has no forecast, or only one that is more than
`stale-after-ticks` ticks old.

## Scoring

Every forecast row is kept. Once a row's reset has passed, the next tick fills in
`actual_leftover` = 100 minus the last reading before that reset, and `scored_at`. If no
reading exists within `score-max-gap` (1 h) before the reset, for example because the app was
off, the row gets `scored_at` but no `actual_leftover`. Comparing `leftover_p10/p50/p90` with
`actual_leftover` over a few weeks shows whether the caution numbers need tuning.

## Worked example (from the spec)

Weekly window of 168 h, resets Monday 00:00. Friday 18:00: 54 h left, 40% used, normal weekend
burn 0.5% per hour.

- Expected leftover: 100 - 40 - 0.5 x 54 = **33%**
- Reserve (Claude settings 20 / 10): 10 + (20 - 10) x 54 / 168 = **13.2%**
- If past weeks put the 10th-percentile leftover at 22%: spendable = 22 - 13.2 = **8.8%**

`ForecastCalculatorTest.workedExampleFromTheSpec` and `ForecastMathsTest` check these numbers.

## Known limits

- Own runs are excluded by time, not by amount. What you used yourself while a run was going is
  dropped with it. If a provider's meter lags, a little of a run's usage can show up after the
  run ended and is then learned as yours. On a plan without a working collector the readings are
  far apart, so one run can remove hours from the baseline.
- The frames overlap heavily, so with only a few weeks of history the percentiles rest on few
  truly independent weeks. Treat p10 as "careful", not as an exact 1-in-10 promise.
- Scoring trusts the reset time the forecast was made with. If a provider moves a reset
  (rolling windows), that row's score is off.
- All weeks weigh the same within `history-days` (56); recent weeks do not count more.
