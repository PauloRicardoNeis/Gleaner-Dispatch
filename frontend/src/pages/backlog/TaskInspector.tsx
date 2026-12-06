// The selected task in the Backlog's inspector: its main action (approve, run now, open run),
// edit and pause, then details, routing (where it runs, why, and its cost against ripe quota)
// and its instructions. `compact` is the phone version shown under the selected row.
import { Button, Group } from "@mantine/core";
import { useNavigate, useSearchParams } from "react-router";
import { useRunNow } from "../../api/dispatchQueries";
import { useTaskAction } from "../../api/queries";
import { Kbd, Meter } from "../../components/ui/parts";
import { InspectorSection, KV } from "../../components/ui/panes";
import { formatPercent } from "../../lib/labels";
import type { TaskView } from "../../lib/model";
import { codeLabel } from "../../lib/tasks";
import { formatDateTime } from "../../lib/time";

export function TaskInspector({ view, compact = false }: { view: TaskView; compact?: boolean }) {
  const navigate = useNavigate();
  const [params, setParams] = useSearchParams();
  const action = useTaskAction(view.id);
  const runNow = useRunNow(view.id);
  const task = view.task;
  const status = task.status;
  const plan = view.plan;
  const usesRipe = plan != null && plan.ripe > 0 && view.cost != null && view.lane !== "running";
  const busy = action.isPending || runNow.isPending;
  const error = action.error ?? runNow.error;

  const edit = () => {
    const next = new URLSearchParams(params);
    next.set("task", view.id);
    next.set("edit", "1");
    next.delete("new");
    setParams(next, { replace: true });
  };

  let primary: { label: string; run: () => void; key?: string } | null = null;
  if (status === "NEEDS_REVIEW") {
    primary = { label: "Approve", run: () => action.mutate("approve"), key: "A" };
  } else if (status === "FAILED") {
    primary = { label: "Retry", run: () => action.mutate("resume") };
  } else if (view.runId != null) {
    primary = { label: "Open run", run: () => navigate(`/runs?run=${view.runId}`) };
  } else if (status === "READY") {
    primary = { label: view.lane === "waiting" ? "Run early" : "Run now", run: () => runNow.mutate(undefined) };
  } else if (status === "PAUSED") {
    primary = { label: "Resume", run: () => action.mutate("resume") };
  }
  const canPause = status === "READY";
  const canCancel = status === "NEEDS_REVIEW" || status === "READY" || status === "PAUSED" || status === "FAILED";

  const buttons = (
    <Group gap={8} className="g-insp-actions" grow={compact}>
      {primary != null && (
        <Button size={compact ? "md" : "sm"} loading={busy} onClick={primary.run} rightSection={primary.key != null && !compact ? <Kbd onAccent>{primary.key}</Kbd> : undefined}>
          {primary.label}
        </Button>
      )}
      <Button size={compact ? "md" : "sm"} variant="default" onClick={edit} rightSection={!compact ? <Kbd>E</Kbd> : undefined}>
        Edit
      </Button>
      {canPause && (
        <Button size={compact ? "md" : "sm"} variant="default" disabled={busy} onClick={() => action.mutate("pause")}>
          Pause
        </Button>
      )}
    </Group>
  );

  const routing = (
    <>
      <KV k="Routes to">{plan?.name ?? "no plan"}{view.routeId != null ? <span className="muted"> · {view.routeName}</span> : null}</KV>
      <KV k="Why">{view.why}</KV>
      <KV k="Est. cost" mono>
        {view.cost != null ? `${formatPercent(view.cost)} of the window` : "not known yet"}
        {view.costLearned ? <span className="muted"> · learned</span> : null}
      </KV>
      {usesRipe && (
        <div className="b-uses">
          <Meter
            width="100%"
            label={`uses ${formatPercent(view.cost!)} of the ${formatPercent(plan.ripe)} ripe`}
            parts={[{ percent: (view.cost! / plan.ripe) * 100, look: view.lane === "ready" ? "acc" : "acc-outline" }]}
          />
          <div className="b-small muted">
            {view.lane === "ready" ? "uses" : "would use"} {Math.round(view.cost! * 10) / 10} of the {Math.round(plan.ripe * 10) / 10} ripe points
          </div>
        </div>
      )}
    </>
  );

  if (compact) {
    return (
      <div className="b-compact">
        <KV k="Why">{view.why}</KV>
        <KV k="Cost" mono>
          {view.cost != null ? formatPercent(view.cost) : "not known yet"}
        </KV>
        {buttons}
        {error != null && <div className="rust b-small">{error.message}</div>}
      </div>
    );
  }

  return (
    <>
      <InspectorSection>
        <div className="g-insp-id">
          Task {view.order != null ? String(view.order).padStart(2, "0") : ""} · {codeLabel(task.kind)}
        </div>
        <h2 className="g-insp-title">{view.title}</h2>
        {buttons}
        {error != null && <div className="rust b-small b-error">{error.message}</div>}
      </InspectorSection>
      <InspectorSection>
        <KV k="Status">{view.statusText}</KV>
        <KV k="Repeats">{view.repeats}</KV>
        {task.deadline != null && <KV k="Due">{formatDateTime(task.deadline)}</KV>}
        {task.workspace?.repo != null && (
          <KV k="Repository" mono>
            {task.workspace.repo}
            {task.workspace.baseBranch != null ? ` @ ${task.workspace.baseBranch}` : ""}
          </KV>
        )}
        {task.delivery != null && <KV k="Delivers as">{codeLabel(task.delivery)}</KV>}
        <KV k="Rank" mono>
          {task.rank ?? "—"}
        </KV>
      </InspectorSection>
      <InspectorSection label="Routing">{routing}</InspectorSection>
      <InspectorSection label="Instructions" grow>
        <div className="g-code">{task.prompt}</div>
        <div className="b-file mono">
          {task.file ?? task.id}
          {canCancel && (
            <button
              type="button"
              className="b-cancel"
              onClick={() => {
                if (window.confirm(`Cancel "${view.title}"? It will not run, and this cannot be undone here.`)) {
                  action.mutate("cancel");
                }
              }}
            >
              Cancel task
            </button>
          )}
        </div>
      </InspectorSection>
    </>
  );
}
