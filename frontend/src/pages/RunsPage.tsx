// Runs: history and live runs. It answers "what did the dispatcher do, and what did it cost?".
// Left, filters by result and plan; middle, the runs by day; right, the selected run with its
// cost against the estimate, steps and live output. On a phone: chips, a list, details under
// the selected row. Keys: J/K move, Enter opens the full run, S stops a running run, / filter.
import { TextInput } from "@mantine/core";
import { Fragment, useEffect, useRef, useState } from "react";
import { useNavigate, useSearchParams } from "react-router";
import type { Run } from "../api/client";
import { useCancelRun } from "../api/dispatchQueries";
import { useModel } from "../api/useModel";
import { markRunsSeen } from "../components/frame/runsSeen";
import { usePageKeys } from "../components/frame/usePageKeys";
import { Kbd, Notice, StatusDot } from "../components/ui/parts";
import { FilterChips, FilterGroup, PageBar, Panes, StatusBar, type FilterOption } from "../components/ui/panes";
import { formatPercent } from "../lib/labels";
import { runCost, runDot, runResult, runResultText, type RunResult } from "../lib/model";
import { isActiveRun, runDuration } from "../lib/runs";
import { formatDayClock, sameDay } from "../lib/time";
import { RunInspector } from "./runs/RunInspector";
import { useIsPhone } from "../components/ui/useIsPhone";
import "./runs/runs.css";

type ResultFilter = "all" | RunResult;

const RESULT_LABELS: Record<RunResult, string> = { running: "Running", finished: "Finished", failed: "Failed", stopped: "Stopped" };

export function RunsPage() {
  const model = useModel();
  const isPhone = useIsPhone();
  const navigate = useNavigate();
  const [params, setParams] = useSearchParams();
  const [result, setResult] = useState<ResultFilter>("all");
  const [plan, setPlan] = useState("all");
  const [text, setText] = useState("");
  const filterRef = useRef<HTMLInputElement>(null);
  const cancel = useCancelRun();

  useEffect(() => {
    markRunsSeen();
    return markRunsSeen;
  }, []);

  const titles = new Map(model.tasks.map((view) => [view.id, view.title]));
  const planNames = new Map(model.plans.map((candidate) => [candidate.id, candidate.name]));
  const titleOf = (run: Run) => titles.get(run.taskId ?? "") ?? run.taskId ?? "";
  const q = text.trim().toLowerCase();
  const runs = model.runs.filter(
    (run) =>
      (result === "all" || runResult(run) === result) &&
      (plan === "all" || run.planId === plan) &&
      (q === "" || `#${run.id} ${titleOf(run)}`.toLowerCase().includes(q)),
  );
  const selectedId = Number(params.get("run"));
  const selected = model.runs.find((run) => run.id === selectedId) ?? (isPhone ? null : (runs[0] ?? null));
  const select = (id: number | null) => {
    const next = new URLSearchParams(params);
    if (id == null) {
      next.delete("run");
    } else {
      next.set("run", String(id));
    }
    setParams(next, { replace: true });
  };
  const move = (step: number) => {
    if (runs.length === 0) {
      return;
    }
    const index = selected != null ? runs.findIndex((run) => run.id === selected.id) : -1;
    const next = runs[Math.min(runs.length - 1, Math.max(0, index + step))]!;
    select(next.id ?? null);
    document.getElementById(`run-row-${next.id}`)?.scrollIntoView({ block: "nearest" });
  };
  usePageKeys([
    ["j", () => move(1)],
    ["k", () => move(-1)],
    ["ArrowDown", () => move(1)],
    ["ArrowUp", () => move(-1)],
    ["Enter", () => selected != null && navigate(`/runs/${selected.id}`)],
    ["s", () => selected != null && isActiveRun(selected) && window.confirm(`Stop run #${selected.id}?`) && cancel.mutate(selected.id ?? 0)],
    ["/", () => filterRef.current?.focus()],
  ]);

  const count = (value: RunResult) => model.runs.filter((run) => runResult(run) === value).length;
  const resultOptions: FilterOption<ResultFilter>[] = [
    { value: "all", label: "All", count: model.runs.length },
    ...(["running", "finished", "failed", "stopped"] as const)
      .map((value) => ({ value, label: RESULT_LABELS[value], count: count(value), dot: runDot(value) }))
      .filter((option) => option.count > 0 || option.value !== "stopped"),
  ];
  const planOptions = model.plans.map((candidate) => ({
    value: candidate.id,
    label: candidate.name,
    count: model.runs.filter((run) => run.planId === candidate.id).length,
  }));
  const runningCount = count("running");
  const failedCount = count("failed");

  const bar = (
    <PageBar title="Runs" summary={`${model.runs.length} runs${runningCount > 0 ? ` · ${runningCount} running` : ""}`}>
      {!isPhone && (
        <TextInput
          ref={filterRef}
          size="xs"
          w={200}
          placeholder="Filter runs"
          value={text}
          onChange={(event) => setText(event.currentTarget.value)}
          onKeyDown={(event) => event.key === "Escape" && event.currentTarget.blur()}
          rightSection={<Kbd>/</Kbd>}
          aria-label="Filter runs"
        />
      )}
    </PageBar>
  );

  // Runs by day, newest first, as the backend sends them.
  const days: { label: string; runs: Run[] }[] = [];
  for (const run of runs) {
    const at = Date.parse(run.startedAt ?? run.createdAt ?? "");
    const label = dayLabel(at, model.nowMs);
    const last = days[days.length - 1];
    if (last?.label === label) {
      last.runs.push(run);
    } else {
      days.push({ label, runs: [run] });
    }
  }

  const empty =
    model.runs.length === 0 ? (
      <Notice>No runs yet. In dry-run mode the dispatcher only says what it would run; switch to live in application.yaml.</Notice>
    ) : runs.length === 0 ? (
      <Notice>No runs match the filters.</Notice>
    ) : null;

  if (isPhone) {
    return (
      <>
        {bar}
        <FilterChips label="Result" options={resultOptions} value={result} onChange={setResult} />
        {empty}
        {days.map((day) => (
          <Fragment key={day.label}>
            <div className="g-day">{day.label}</div>
            {day.runs.map((run) => (
              <Fragment key={run.id}>
                <button type="button" className="b-prow" aria-current={run.id === selected?.id || undefined} onClick={() => select(run.id === selected?.id ? null : (run.id ?? null))}>
                  <StatusDot kind={runDot(runResult(run))} />
                  <span className="b-prow-text">
                    <b>{titleOf(run)}</b>
                    <span>
                      #{run.id} · {planNames.get(run.planId ?? "") ?? run.planId} · {runResultText(run)}
                    </span>
                  </span>
                  <span className="mono r-time">{elapsed(run, model.nowMs)}</span>
                </button>
                {run.id === selected?.id && (
                  <div className="b-pdetail">
                    <RunInspector run={run} compact />
                  </div>
                )}
              </Fragment>
            ))}
          </Fragment>
        ))}
      </>
    );
  }

  const side = (
    <>
      <FilterGroup label="Result" options={resultOptions} value={result} onChange={setResult} />
      <FilterGroup label="Plan" options={planOptions} value={plan} onChange={(value) => setPlan(value === plan ? "all" : value)} />
    </>
  );

  const main = (
    <>
      {model.loading && <Notice>Loading the runs…</Notice>}
      {!model.loading && empty}
      {runs.length > 0 && (
        <div className="g-table r-table" role="group" aria-label="Runs">
          <div className="g-tr g-th" aria-hidden>
            <span className="r-c-n">Run</span>
            <span className="r-c-t">Task</span>
            <span className="r-c-p">Plan</span>
            <span className="r-c-s">Started</span>
            <span className="r-c-d">Time</span>
            <span className="r-c-c">Cost</span>
            <span className="r-c-r">Result</span>
          </div>
          {days.map((day) => (
            <Fragment key={day.label}>
              <div className="g-day">{day.label}</div>
              {day.runs.map((run) => {
                const cost = runCost(run, model.plans);
                return (
                  <button
                    key={run.id}
                    id={`run-row-${run.id}`}
                    type="button"
                        aria-current={run.id === selected?.id || undefined}
                    className="g-tr"
                    onClick={() => select(run.id ?? null)}
                    onDoubleClick={() => navigate(`/runs/${run.id}`)}
                  >
                    <span className="r-c-n mono">#{run.id}</span>
                    <span className="r-c-t">{titleOf(run)}</span>
                    <span className="r-c-p">{planNames.get(run.planId ?? "") ?? run.planId}</span>
                    <span className="r-c-s mono">{run.startedAt != null ? formatDayClock(run.startedAt) : "queued"}</span>
                    <span className="r-c-d mono">{elapsed(run, model.nowMs)}</span>
                    <span className="r-c-c mono">{cost != null ? formatPercent(cost) : "—"}</span>
                    <span className="r-c-r">
                      <StatusDot kind={runDot(runResult(run))} />
                      {runResultText(run)}
                    </span>
                  </button>
                );
              })}
            </Fragment>
          ))}
        </div>
      )}
    </>
  );

  return (
    <>
      {bar}
      <Panes side={side} main={main} inspector={selected != null ? <RunInspector run={selected} /> : <div className="g-empty-insp">Select a run to see its details.</div>} />
      <StatusBar
        items={[[`${model.runs.length} RUNS`, runningCount > 0 ? `${runningCount} RUNNING` : null, failedCount > 0 ? `${failedCount} FAILED` : null].filter(Boolean).join(" · ")]}
        keys="J/K MOVE · ENTER OPEN · S STOP · / FILTER"
      />
    </>
  );
}

function elapsed(run: Run, nowMs: number): string {
  return run.startedAt == null ? "—" : runDuration(run, nowMs);
}

function dayLabel(atMs: number, nowMs: number): string {
  if (Number.isNaN(atMs)) {
    return "Not started";
  }
  if (sameDay(atMs, nowMs)) {
    return "Today";
  }
  if (sameDay(atMs, nowMs - 24 * 3_600_000)) {
    return "Yesterday";
  }
  return new Date(atMs).toLocaleDateString(undefined, { weekday: "long", day: "numeric", month: "short" });
}
