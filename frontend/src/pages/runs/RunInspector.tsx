// The selected run: stop it or open its task, its status and cost against the estimate, where
// it delivers, why it started, its steps and the live output (the end of its transcript).
// `compact` is the phone version, shown under the selected row.
import { Button, Group } from "@mantine/core";
import { useNavigate } from "react-router";
import type { Run } from "../../api/client";
import { ApiError } from "../../api/client";
import { useCancelRun, useDecisionHistory, useTranscript } from "../../api/dispatchQueries";
import { useModel } from "../../api/useModel";
import { Kbd, Meter } from "../../components/ui/parts";
import { InspectorSection, KV } from "../../components/ui/panes";
import { formatPercent } from "../../lib/labels";
import { runCost, runResult, runResultText } from "../../lib/model";
import { isActiveRun, isHttpLink, runDuration } from "../../lib/runs";
import { formatClock } from "../../lib/time";
import { parseTranscript } from "../../lib/transcript";

export function RunInspector({ run, compact = false }: { run: Run; compact?: boolean }) {
  const model = useModel();
  const navigate = useNavigate();
  const cancel = useCancelRun();
  const active = isActiveRun(run);
  const task = model.tasks.find((view) => view.id === run.taskId);
  const plan = model.plans.find((candidate) => candidate.id === run.planId);
  const cost = runCost(run, model.plans);
  const estimate = run.estimatePercent ?? task?.cost ?? null;

  const stop = () => {
    if (window.confirm(`Stop run #${run.id}? The agent is stopped and the task is paused.`)) {
      cancel.mutate(run.id ?? 0);
    }
  };

  const buttons = (
    <Group gap={8} className="g-insp-actions" grow={compact}>
      {active && (
        <Button size={compact ? "md" : "sm"} variant="default" loading={cancel.isPending} onClick={stop} rightSection={!compact ? <Kbd>S</Kbd> : undefined}>
          Stop run
        </Button>
      )}
      {task != null && (
        <Button size={compact ? "md" : "sm"} variant="default" onClick={() => navigate(`/backlog?task=${encodeURIComponent(task.id)}`)}>
          Open task
        </Button>
      )}
      {!compact && (
        <Button size="sm" variant="default" onClick={() => navigate(`/runs/${run.id}`)} rightSection={<Kbd>↵</Kbd>}>
          Full run
        </Button>
      )}
    </Group>
  );

  const facts = (
    <>
      <KV k="Status">
        {active ? (
          <span className="r-status">
            <span className="r-live" aria-hidden />
            {run.status === "QUEUED" ? "queued" : `running for ${runDuration(run, model.nowMs)}`}
          </span>
        ) : (
          `${runResultText(run)}${run.startedAt != null ? `, took ${runDuration(run, model.nowMs)}` : ""}`
        )}
      </KV>
      <KV k={active ? "Cost so far" : "Cost"} mono>
        {cost != null ? formatPercent(cost) : "not measured"}
        {estimate != null ? ` of an estimated ${formatPercent(estimate)}` : ""}
      </KV>
      {cost != null && estimate != null && estimate > 0 && (
        <Meter width="100%" label={`${formatPercent(cost)} of an estimated ${formatPercent(estimate)}`} parts={[{ percent: (cost / estimate) * 100, look: cost > estimate ? "rust" : "acc" }]} />
      )}
      {(run.branch != null || run.resultLink != null) && (
        <KV k="Delivers to" mono>
          {run.resultLink != null && isHttpLink(run.resultLink) ? (
            <a href={run.resultLink} target="_blank" rel="noreferrer">
              {run.branch ?? run.resultLink}
            </a>
          ) : (
            (run.branch ?? run.resultLink)
          )}
        </KV>
      )}
      <WhyNow run={run} />
    </>
  );

  if (compact) {
    return (
      <div className="r-compact">
        {facts}
        <LiveOutput run={run} />
        {buttons}
      </div>
    );
  }

  return (
    <>
      <InspectorSection>
        <div className="g-insp-id">
          Run #{run.id} · {plan?.name ?? run.planId}
        </div>
        <h2 className="g-insp-title">{task?.title ?? run.taskId}</h2>
        {buttons}
        {cancel.isError && <div className="rust b-small">{cancel.error.message}</div>}
      </InspectorSection>
      <InspectorSection>{facts}</InspectorSection>
      <InspectorSection label="Steps">
        <Steps run={run} planName={plan?.name ?? run.planId ?? "its plan"} />
      </InspectorSection>
      <InspectorSection label={active ? "Live output" : "Last output"} grow>
        <LiveOutput run={run} />
      </InspectorSection>
    </>
  );
}

function WhyNow({ run }: { run: Run }) {
  const decisions = useDecisionHistory(true);
  const startedMs = Date.parse(run.startedAt ?? run.createdAt ?? "");
  const decision = (decisions.data ?? []).find(
    (candidate) => candidate.taskId === run.taskId && candidate.decision === "LAUNCHED" && Math.abs(Date.parse(candidate.at ?? "") - startedMs) < 20 * 60 * 1000,
  );
  return <KV k="Why now">{decision?.reason != null && decision.reason !== "" ? decision.reason : decision != null ? "ripe quota was open and it was next in line" : "started by hand, or before the decision log"}</KV>;
}

function Steps({ run, planName }: { run: Run; planName: string }) {
  const steps: { at: string; text: string; live?: boolean }[] = [];
  if (run.createdAt != null) {
    steps.push({ at: run.createdAt, text: "picked by the dispatcher" });
  }
  if (run.startedAt != null) {
    steps.push({ at: run.startedAt, text: `started on ${planName}` });
  }
  if (run.endedAt != null) {
    steps.push({ at: run.endedAt, text: runResultText(run) });
  } else if (runResult(run) === "running") {
    steps.push({ at: new Date().toISOString(), text: "working", live: true });
  }
  return (
    <div className="r-steps">
      {steps.map((step, index) => (
        <div key={index} className="g-kv">
          <span className="mono">{formatClock(step.at)}</span>
          <span className={step.live ? "acc" : undefined}>{step.text}</span>
        </div>
      ))}
    </div>
  );
}

/** The last lines of the transcript; reloads every 5 seconds while the run is active. */
function LiveOutput({ run }: { run: Run }) {
  const transcript = useTranscript(run.id ?? 0, run.id != null, isActiveRun(run));
  if (transcript.isPending) {
    return <div className="muted b-small">Loading…</div>;
  }
  if (transcript.isError) {
    const notYet = transcript.error instanceof ApiError && transcript.error.status === 404;
    return <div className="muted b-small">{notYet ? "Nothing written yet." : transcript.error.message}</div>;
  }
  const entries = parseTranscript(transcript.data, 40).entries.slice(-8);
  if (entries.length === 0) {
    return <div className="muted b-small">Nothing written yet.</div>;
  }
  return (
    <div className="g-code r-output" aria-live="polite">
      {entries.map((entry, index) => (
        <div key={index} data-kind={entry.kind}>
          <span className="r-out-label">{entry.label}</span> {entry.text}
        </div>
      ))}
    </div>
  );
}
