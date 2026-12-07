// Plans: usage and forecast per plan (the old Usage and Forecast pages, merged). It answers
// "why is this much ripe?". Left, the plans; middle, four figures, the usage and forecast chart
// and the readings; right, the sum behind the ripe number, the dispatch rules and the planned work.
// On a phone: plan chips, figures, chart, the sum, then the readings.
import { Button, SegmentedControl } from "@mantine/core";
import { useSearchParams } from "react-router";
import { usePauseChange } from "../api/dispatchQueries";
import { useSamples, useWindows } from "../api/queries";
import { useModel } from "../api/useModel";
import { useAppActions } from "../components/frame/actions";
import { usePageKeys } from "../components/frame/usePageKeys";
import { Kbd, Meter, Notice, StatTile, StatusDot } from "../components/ui/parts";
import {
  FilterChips,
  InspectorSection,
  KV,
  PageBar,
  Panes,
  StatusBar,
  } from "../components/ui/panes";
import { formatPercent, sourceLabel, windowKindLabel } from "../lib/labels";
import { linedUp, planDot, type PlanView } from "../lib/model";
import { readings, ripeSum, rangeAtReset } from "../lib/plans";
import { formatDayClock, formatDuration, MINUTE_MS } from "../lib/time";
import { UsageChart } from "./plans/UsageChart";
import { useIsPhone } from "../components/ui/useIsPhone";
import "./plans/plans.css";

export function PlansPage() {
  const model = useModel();
  const isPhone = useIsPhone();
  const actions = useAppActions();
  const [params, setParams] = useSearchParams();
  const plans = model.plans;
  const plan = plans.find((candidate) => candidate.id === params.get("plan")) ?? plans[0] ?? null;
  const windowId = params.get("window");
  const window = plan?.windows.find((candidate) => candidate.windowId === windowId) ?? plan?.window ?? null;

  const select = (planId: string, nextWindow?: string) => {
    const next = new URLSearchParams(params);
    next.set("plan", planId);
    if (nextWindow != null) {
      next.set("window", nextWindow);
    } else {
      next.delete("window");
    }
    setParams(next, { replace: true });
  };
  const move = (step: number) => {
    if (plan == null || plans.length === 0) {
      return;
    }
    const index = plans.findIndex((candidate) => candidate.id === plan.id);
    select(plans[(index + step + plans.length) % plans.length]!.id);
  };
  usePageKeys([
    ["j", () => move(1)],
    ["k", () => move(-1)],
  ]);

  const ripeCount = plans.filter((candidate) => candidate.state === "ripe").length;
  const counts = (["ripe", "held", "learning", "stale"] as const)
    .map((state) => [state, plans.filter((candidate) => candidate.state === state).length] as const)
    .filter(([, count]) => count > 0)
    .map(([state, count]) => `${count} ${state === "stale" ? "need a reading" : state}`);

  const windowPicker =
    plan != null && plan.windows.length > 1 ? (
      <SegmentedControl
        size="xs"
        value={window?.windowId ?? ""}
        onChange={(value) => select(plan.id, value)}
        data={plan.windows.map((candidate) => ({ value: candidate.windowId ?? "", label: windowKindLabel(candidate.kind) }))}
        aria-label="Window"
      />
    ) : null;

  const bar = (
    <PageBar title="Plans" summary={`${plans.length} plans · ${ripeCount} with ripe quota`}>
      {!isPhone && windowPicker}
      <Button variant={isPhone ? "filled" : "default"} onClick={() => actions.recordReading(plan?.id)} rightSection={<Kbd>R</Kbd>}>
        Record a reading
      </Button>
    </PageBar>
  );

  if (model.loading || plan == null) {
    return (
      <>
        {bar}
        <Notice tone={model.error != null ? "rust" : undefined}>
          {model.error != null
            ? `Could not reach the backend: ${model.error.message}`
            : model.loading
              ? "Loading the plans…"
              : "No plans yet. Add one to config/plans.yaml; the backend reads it on start."}
        </Notice>
      </>
    );
  }

  const planList = (
    <>
      <div className="g-cap g-side-cap">Plans</div>
      {plans.map((candidate) => (
        <button
          key={candidate.id}
          type="button"
          className="p-plan"
          aria-pressed={candidate.id === plan.id}
          onClick={() => select(candidate.id)}
        >
          <span className="p-plan-text">
            <b>{candidate.name}</b>
            <span className="p-plan-line">
              <StatusDot kind={planDot(candidate.state)} />
              {candidate.line}
            </span>
          </span>
          <span className="mono p-plan-num" data-ripe={candidate.state === "ripe" || undefined}>
            {formatPercent(candidate.ripe)}
          </span>
        </button>
      ))}
      <div className="g-cap g-side-cap">Legend</div>
      <div className="p-legend">
        <span>
          <StatusDot kind="ripe" />
          Ripe: lost at the reset
        </span>
        <span>
          <i className="p-key-range" />
          Forecast range
        </span>
        <span>
          <i className="p-key-used" />
          Used so far
        </span>
      </div>
    </>
  );

  const main = <PlanMain plan={plan} windowId={window?.windowId ?? null} nowMs={model.nowMs} compact={isPhone} />;
  const inspector = <PlanInspector plan={plan} windowId={window?.windowId ?? null} />;

  if (isPhone) {
    return (
      <>
        {bar}
        <FilterChips
          label="Plans"
          value={plan.id}
          onChange={(id) => select(id)}
          options={plans.map((candidate) => ({
            value: candidate.id,
            label: candidate.name,
            count: Math.round(candidate.ripe * 10) / 10,
            dot: candidate.state === "ripe" ? undefined : planDot(candidate.state),
          }))}
        />
        {windowPicker != null && <div className="p-phone-window">{windowPicker}</div>}
        {main}
        {inspector}
        <PhoneReadings plan={plan} windowId={window?.windowId ?? null} nowMs={model.nowMs} />
      </>
    );
  }

  return (
    <>
      {bar}
      <Panes side={planList} main={main} inspector={inspector} />
      <StatusBar items={[`${plans.length} PLANS${counts.length > 0 ? ` · ${counts.join(" · ").toUpperCase()}` : ""}`]} keys="J/K MOVE · R RECORD A READING · G THEN P PLANS" />
    </>
  );
}

/** The time span of a window: from its start to its reset (or to now when the reset is unknown). */
function useWindowSpan(plan: PlanView, windowId: string | null, nowMs: number) {
  const windows = useWindows();
  const status = plan.windows.find((candidate) => candidate.windowId === windowId) ?? null;
  const lengthMinutes =
    windows.data?.find((candidate) => candidate.id === windowId)?.lengthMinutes ??
    plan.dispatch?.windows?.find((candidate) => candidate.windowId === windowId)?.lengthMinutes ??
    7 * 24 * 60;
  const resetsAt = status?.forecast?.resetsAt ?? status?.latest?.resetsAt;
  const toMs = resetsAt != null ? Date.parse(resetsAt) : nowMs;
  const fromMs = toMs - lengthMinutes * MINUTE_MS;
  // Rounded to the minute so the query key stays the same between renders.
  const rangeHours = Math.max(1, Math.ceil((nowMs - fromMs) / 60_000) / 60 + 1);
  return { status, resetsAt, fromMs, toMs, rangeHours };
}

function PlanMain({ plan, windowId, nowMs, compact }: { plan: PlanView; windowId: string | null; nowMs: number; compact: boolean }) {
  const { status, resetsAt, fromMs, toMs, rangeHours } = useWindowSpan(plan, windowId, nowMs);
  const forecast = status?.forecast ?? null;
  const samples = useSamples(windowId ?? "", rangeHours);
  const sampleList = windowId != null ? (samples.data?.samples ?? []) : [];
  const range = forecast != null ? rangeAtReset(forecast) : null;
  const latest = status?.latest ?? null;
  const ripe = forecast?.spendablePercent ?? 0;

  return (
    <div className="p-main">
      <div className="p-stats" data-compact={compact || undefined}>
        <StatTile
          label="Ripe now"
          value={formatPercent(ripe)}
          tone={ripe > 0 ? "acc" : "dim"}
          note={ripe > 0 ? "safe to spend before the reset" : plan.state === "learning" ? "still learning your pattern" : "nothing spare in this window"}
        />
        <StatTile
          label="Used so far"
          value={latest?.usedPercent != null ? formatPercent(latest.usedPercent) : "—"}
          note={latest?.takenAt != null ? `reading is ${formatDuration(nowMs - Date.parse(latest.takenAt))} old` : "no reading yet"}
        />
        <StatTile
          label="Forecast at reset"
          value={range != null ? `${Math.round(range.low)}–${Math.round(range.high)}%` : "—"}
          note={range != null ? "your own use, cautious to likely" : "needs more history"}
        />
        <StatTile
          label="Reset"
          value={resetsAt != null ? formatDuration(toMs - nowMs) : "—"}
          note={resetsAt != null ? formatDayClock(toMs) : "unknown until the first reading"}
        />
      </div>
      <div className="p-chart-wrap">
        <div className="g-cap">Usage and forecast, {windowKindLabel(status?.kind).toLowerCase()}</div>
        <UsageChart fromMs={fromMs} toMs={toMs} nowMs={nowMs} samples={sampleList} forecast={forecast} height={compact ? 220 : 250} />
      </div>
      {!compact && <Readings samples={sampleList} compact={false} loading={samples.isPending} />}
    </div>
  );
}

/** Phone: the readings come last, after the sum behind the ripe number, and only the latest ten. */
function PhoneReadings({ plan, windowId, nowMs }: { plan: PlanView; windowId: string | null; nowMs: number }) {
  const { rangeHours } = useWindowSpan(plan, windowId, nowMs);
  const samples = useSamples(windowId ?? "", rangeHours);
  return <Readings samples={windowId != null ? (samples.data?.samples ?? []) : []} compact loading={samples.isPending} />;
}

function Readings({ samples, compact, loading }: { samples: Parameters<typeof readings>[0]; compact: boolean; loading: boolean }) {
  const list = readings(samples).slice(0, compact ? 10 : 50);
  if (compact) {
    return (
      <section className="p-readings-phone">
        <div className="g-cap p-sec-label">Readings</div>
        {list.length === 0 && <div className="g-notice">{loading ? "Loading…" : "No readings in this window yet."}</div>}
        {list.map(({ sample, change }) => (
          <div key={sample.id ?? sample.takenAt} className="p-reading-row">
            <div>
              <div className="mono">{formatDayClock(sample.takenAt ?? "")}</div>
              <div className="muted p-small">
                {sourceLabel(sample.source)}
                {change != null ? ` · ${change >= 0 ? "+" : ""}${change.toFixed(1)} since last` : ""}
              </div>
            </div>
            <span className="mono">{formatPercent(sample.usedPercent ?? 0)}</span>
          </div>
        ))}
      </section>
    );
  }
  return (
    <div className="g-table p-readings" role="table" aria-label="Readings">
      <div className="g-tr g-th" role="row">
        <span className="p-c-when" role="columnheader">Reading</span>
        <span className="p-c-used" role="columnheader">Used</span>
        <span className="p-c-src" role="columnheader">Source</span>
        <span className="p-c-change" role="columnheader">Change</span>
      </div>
      {list.length === 0 && (
        <div className="g-notice" role="row">
          <span role="cell">{loading ? "Loading…" : "No readings in this window yet."}</span>
        </div>
      )}
      {list.map(({ sample, change }) => (
        <div key={sample.id ?? sample.takenAt} className="g-tr" role="row">
          <span className="p-c-when mono" role="cell">{formatDayClock(sample.takenAt ?? "")}</span>
          <span className="p-c-used mono" role="cell">{formatPercent(sample.usedPercent ?? 0)}</span>
          <span className="p-c-src" role="cell">{sourceLabel(sample.source)}</span>
          <span className="p-c-change muted" role="cell">{change != null ? `${change >= 0 ? "+" : ""}${change.toFixed(1)} since last` : ""}</span>
        </div>
      ))}
    </div>
  );
}

function PlanInspector({ plan, windowId }: { plan: PlanView; windowId: string | null }) {
  const model = useModel();
  const pause = usePauseChange();
  const isPhone = useIsPhone();
  const forecast = plan.windows.find((candidate) => candidate.windowId === windowId)?.forecast ?? null;
  const sum = forecast != null ? ripeSum(forecast) : null;
  const caution = plan.status.plan?.caution;
  const planned = model.tasks.filter(
    (task) => task.plan?.id === plan.id && (task.lane === "ready" || task.lane === "recurring" || task.lane === "running"),
  );
  const lined = linedUp(model.tasks, plan.id);
  const pausedHere = plan.dispatch?.paused === true;
  const index = model.plans.findIndex((candidate) => candidate.id === plan.id) + 1;

  return (
    <>
      {!isPhone && (
        <InspectorSection>
          <div className="g-insp-id">
            Plan {String(index).padStart(2, "0")} · {plan.provider}
          </div>
          <h2 className="g-insp-title">{plan.name}</h2>
          <div className="g-insp-actions">
            <Button
              variant="default"
              loading={pause.isPending}
              onClick={() => pause.mutate({ action: pausedHere ? "resume" : "pause", planId: plan.id })}
            >
              {pausedHere ? "Resume dispatch" : "Pause dispatch"}
            </Button>
          </div>
        </InspectorSection>
      )}
      <InspectorSection label={`Why ${formatPercent(forecast?.spendablePercent ?? 0)} is ripe`}>
        {sum == null ? (
          <p className="p-note">
            {forecast?.status === "COLD_START"
              ? "Nothing is ripe while the app is still learning how you use this plan."
              : "There is no forecast for this window yet. Record a reading to start one."}
          </p>
        ) : (
          <>
            <KV k="Limit" mono>
              100%
            </KV>
            <KV k="Your use" mono>
              − {formatPercent(sum.cautiousUse)} cautious forecast
            </KV>
            <KV k="Kept for you" mono>
              − {formatPercent(sum.reserve)} reserve
            </KV>
            <KV k="Ripe" mono>
              <span className="acc">= {formatPercent(sum.ripe)}</span>
            </KV>
            <p className="p-note">The forecast gets less cautious as the reset gets closer.</p>
          </>
        )}
        {plan.dispatch?.budgetReason != null && (
          <p className="p-note">Dispatcher: {plan.dispatch.budgetReason}.</p>
        )}
      </InspectorSection>
      {!isPhone && caution != null && (
        <InspectorSection label="Dispatch rules">
          <KV k="Caution">trusts the p{caution.percentile ?? 10} forecast</KV>
          <KV k="Keep free">
            {formatPercent(caution.startReserve ?? 0)} at the start, down to {formatPercent(caution.floor ?? 0)} at the reset
          </KV>
          <KV k="Protected">
            {(caution.protectedHours ?? 0) > 0 ? `nothing spent in the last ${caution.protectedHours} h` : "none"}
          </KV>
        </InspectorSection>
      )}
      <InspectorSection label="Planned on this plan" grow={!isPhone}>
        {planned.length === 0 && <p className="p-note">Nothing is lined up on this plan.</p>}
        {planned.map((task) => (
          <div key={task.id} className="g-kv">
            <span className="mono">{task.cost != null ? formatPercent(task.cost) : "—"}</span>
            <span>
              {task.title}
              {task.lane === "recurring" ? `, ${task.repeats}` : ""}
              {task.lane === "running" ? ", running" : ""}
            </span>
          </div>
        ))}
        {plan.ripe > 0 && (
          <div className="p-planned">
            <Meter
              width="100%"
              label={`${formatPercent(lined)} of the ${formatPercent(plan.ripe)} ripe is planned`}
              parts={[{ percent: (lined / plan.ripe) * 100, look: "acc" }]}
            />
            <div className="p-note">
              {Math.round(lined * 10) / 10} of the {Math.round(plan.ripe * 10) / 10} ripe points are planned
            </div>
          </div>
        )}
      </InspectorSection>
    </>
  );
}
