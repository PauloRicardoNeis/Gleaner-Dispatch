// The full run (/runs/:id): the whole transcript in the middle, and on the right the facts of
// the run, the usage of each window before and after, the prompt as it was sent and the files.
// Reloads every 5 seconds while the run is active.
import { Button } from "@mantine/core";
import { Link, useNavigate, useParams } from "react-router";
import type { Run } from "../api/client";
import { ApiError } from "../api/client";
import { useCancelRun, useRun, useTranscript } from "../api/dispatchQueries";
import { useModel } from "../api/useModel";
import { Notice, StatusDot } from "../components/ui/parts";
import { InspectorSection, KV, PageBar, Panes, StatusBar } from "../components/ui/panes";
import { formatPercent, windowKindLabel } from "../lib/labels";
import { runCost, runDot, runResult, runResultText } from "../lib/model";
import { isActiveRun, isHttpLink, runDuration, usageRows } from "../lib/runs";
import { formatDateTime } from "../lib/time";
import { parseTranscript } from "../lib/transcript";
import "./runs/runs.css";

/** A long run prints thousands of lines; rendering them all would freeze the page. */
const MAX_LINES = 500;

export function RunDetailPage() {
  const params = useParams();
  const id = Number(params.id);
  if (!Number.isInteger(id) || id <= 0) {
    return (
      <>
        <PageBar title="Run" />
        <Notice action={<Link to="/runs">All runs</Link>}>"{params.id}" is not a run number.</Notice>
      </>
    );
  }
  return <RunDetail id={id} />;
}

function RunDetail({ id }: { id: number }) {
  const run = useRun(id);
  const model = useModel();
  const navigate = useNavigate();
  const cancel = useCancelRun();
  const data = run.data;
  const title = model.tasks.find((view) => view.id === data?.taskId)?.title ?? data?.taskId ?? "";

  return (
    <>
      <PageBar title={`Run #${id}`} summary={title}>
        <Button variant="default" onClick={() => navigate(`/runs?run=${id}`)}>
          All runs
        </Button>
        {data != null && isActiveRun(data) && (
          <Button
            variant="default"
            loading={cancel.isPending}
            onClick={() => window.confirm(`Stop run #${id}? The agent is stopped and the task is paused.`) && cancel.mutate(id)}
          >
            Stop run
          </Button>
        )}
      </PageBar>
      {run.isPending && <Notice>Loading…</Notice>}
      {run.isError && <Notice tone="rust">Could not load run #{id}: {run.error.message}</Notice>}
      {data != null && (
        <>
          <Panes main={<Transcript run={data} />} inspector={<Facts run={data} />} />
          <StatusBar items={[runResultText(data).toUpperCase()]} keys="G THEN R RUNS" />
        </>
      )}
    </>
  );
}

function Transcript({ run }: { run: Run }) {
  const transcript = useTranscript(run.id ?? 0, true, isActiveRun(run));
  if (transcript.isPending) {
    return <Notice>Loading the transcript…</Notice>;
  }
  if (transcript.isError) {
    const notYet = transcript.error instanceof ApiError && transcript.error.status === 404;
    return <Notice>{notYet ? "No transcript yet. The run has not written anything." : transcript.error.message}</Notice>;
  }
  const parsed = parseTranscript(transcript.data, MAX_LINES);
  if (parsed.totalLines === 0) {
    return <Notice>The transcript is empty.</Notice>;
  }
  return (
    <div className="r-transcript">
      <div className="g-cap">
        Transcript{isActiveRun(run) ? ", reloads every 5 seconds" : ""}
      </div>
      {parsed.totalLines > parsed.shownLines && (
        <p className="muted b-small">
          Showing the last {parsed.shownLines} of {parsed.totalLines} lines
          {run.transcriptPath != null ? `. The full file is ${run.transcriptPath}` : ""}.
        </p>
      )}
      <ol>
        {parsed.entries.map((entry, index) => (
          <li key={index} data-kind={entry.kind}>
            <span className="r-tr-label mono">{entry.label}</span>
            <span className="r-tr-text">{entry.text}</span>
          </li>
        ))}
      </ol>
    </div>
  );
}

function Facts({ run }: { run: Run }) {
  const model = useModel();
  const plan = model.plans.find((candidate) => candidate.id === run.planId);
  const cost = runCost(run, model.plans);
  const rows = usageRows(run.usageBefore, run.usageAfter);
  const kindOf = (windowId: string) => plan?.windows.find((window) => window.windowId === windowId)?.kind;
  return (
    <>
      <InspectorSection>
        <KV k="Status">
          <span className="r-status">
            <StatusDot kind={runDot(runResult(run))} />
            {runResultText(run)}
          </span>
        </KV>
        <KV k="Plan">{plan?.name ?? run.planId}</KV>
        <KV k="Executor" mono>
          {run.executorId}
        </KV>
        <KV k="Started">{run.startedAt != null ? formatDateTime(run.startedAt) : "not yet"}</KV>
        {run.endedAt != null && <KV k="Ended">{formatDateTime(run.endedAt)}</KV>}
        <KV k="Took">{runDuration(run, model.nowMs)}</KV>
        <KV k="Cost" mono>
          {cost != null ? formatPercent(cost) : "not measured"}
          {run.estimatePercent != null ? ` of an estimated ${formatPercent(run.estimatePercent)}` : ""}
        </KV>
        {run.message != null && run.message !== "" && <KV k="Message">{run.message}</KV>}
        {(run.resultLink != null || run.branch != null) && (
          <KV k="Result" mono>
            {run.resultLink != null && isHttpLink(run.resultLink) ? (
              <a href={run.resultLink} target="_blank" rel="noreferrer">
                {run.resultLink}
              </a>
            ) : (
              (run.branch ?? run.resultLink)
            )}
          </KV>
        )}
        {run.exitCode != null && (
          <KV k="Exit code" mono>
            {run.exitCode}
          </KV>
        )}
      </InspectorSection>
      {rows.length > 0 && (
        <InspectorSection label="Usage before and after">
          {rows.map((row) => (
            <KV key={row.windowId} k={windowKindLabel(kindOf(row.windowId))} mono>
              {row.before != null ? formatPercent(row.before) : "?"} → {row.after != null ? formatPercent(row.after) : "?"}
              {row.change != null ? ` (+${formatPercent(row.change)})` : ""}
            </KV>
          ))}
        </InspectorSection>
      )}
      <InspectorSection label="Prompt, as sent">
        <div className="g-code">{run.prompt ?? "(not stored)"}</div>
      </InspectorSection>
      {(run.worktreePath != null || run.transcriptPath != null) && (
        <InspectorSection label="Files" grow>
          {run.worktreePath != null && (
            <KV k="Worktree" mono>
              {run.worktreePath}
            </KV>
          )}
          {run.transcriptPath != null && (
            <KV k="Transcript" mono>
              {run.transcriptPath}
            </KV>
          )}
        </InspectorSection>
      )}
    </>
  );
}
