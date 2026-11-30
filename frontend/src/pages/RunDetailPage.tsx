// Run detail page (/runs/:id): one run's status and outcome, the prompt exactly as it was sent,
// the plan's usage before and after, where its files are, and the transcript.
// Reloads every 5 seconds while the run is active.
import type { ReactNode } from "react";
import { Link, useParams } from "react-router";
import type { Run } from "../api/client";
import { useRun } from "../api/dispatchQueries";
import { useTasks } from "../api/queries";
import { CancelRunButton } from "../components/CancelRunButton";
import { ErrorNotice } from "../components/ErrorNotice";
import { ResultLink } from "../components/ResultLink";
import { RunStatusChip } from "../components/RunStatusChip";
import { RunTranscript } from "../components/RunTranscript";
import { RunUsageTable } from "../components/RunUsageTable";
import { isActiveRun, runDuration } from "../lib/runs";
import { taskTitles } from "../lib/tasks";
import { formatDateTime } from "../lib/time";
import { useNow } from "../lib/useNow";

export function RunDetailPage() {
  const params = useParams();
  const id = Number(params.id);

  if (!Number.isInteger(id) || id <= 0) {
    return (
      <>
        <BackLink />
        <p className="card empty">"{params.id}" is not a run number.</p>
      </>
    );
  }
  return <RunDetail id={id} />;
}

function BackLink() {
  return (
    <p className="back-link">
      <Link to="/runs">← All runs</Link>
    </p>
  );
}

function RunDetail({ id }: { id: number }) {
  const run = useRun(id);
  const tasks = useTasks();
  const nowMs = useNow();
  const title = taskTitles(tasks.data).get(run.data?.taskId ?? "") ?? run.data?.taskId ?? "unknown task";

  return (
    <>
      <BackLink />
      <div className="page-header">
        <h1>
          Run #{id}
          {run.isSuccess && <span className="muted">: {title}</span>}
        </h1>
        {run.isSuccess && isActiveRun(run.data) && <CancelRunButton runId={id} title={title} />}
      </div>

      {run.isPending && <p className="muted">Loading…</p>}
      {run.isError && <ErrorNotice what={`run #${id}`} error={run.error} />}
      {run.isSuccess && (
        <div className="stack">
          <RunSummary run={run.data} nowMs={Math.max(nowMs, run.dataUpdatedAt)} />
          <section className="card">
            <div className="card-header">
              <h2>Prompt</h2>
              <span className="muted">Exactly as it was sent to the agent.</span>
            </div>
            <pre className="task-prompt run-prompt">{run.data.prompt ?? "(not stored)"}</pre>
          </section>
          <section className="card">
            <div className="card-header">
              <h2>Usage before and after</h2>
              <span className="muted">Used percent of each window of plan {run.data.planId}.</span>
            </div>
            <RunUsageTable before={run.data.usageBefore} after={run.data.usageAfter} />
          </section>
          <RunTranscript runId={id} active={isActiveRun(run.data)} transcriptPath={run.data.transcriptPath} />
        </div>
      )}
    </>
  );
}

/** The card on top: status, message, and the facts of the run. */
function RunSummary({ run, nowMs }: { run: Run; nowMs: number }) {
  return (
    <section className="card">
      <div className="task-head run-summary-head">
        <RunStatusChip status={run.status} />
        {isActiveRun(run) && <span className="muted">This page reloads every 5 seconds until the run is over.</span>}
      </div>
      {run.message != null && run.message !== "" && <p className="run-message">{run.message}</p>}
      <dl className="detail-list">
        <Fact label="Task">
          <code>{run.taskId}</code>
        </Fact>
        <Fact label="Executor">{run.executorId}</Fact>
        <Fact label="Plan">{run.planId}</Fact>
        {run.createdAt != null && <Fact label="Created">{formatDateTime(run.createdAt)}</Fact>}
        <Fact label="Started">{run.startedAt != null ? formatDateTime(run.startedAt) : "not yet"}</Fact>
        {run.endedAt != null && <Fact label="Ended">{formatDateTime(run.endedAt)}</Fact>}
        <Fact label="Duration">{runDuration(run, nowMs)}</Fact>
        <Fact label="Exit code">{run.exitCode != null ? run.exitCode : "none"}</Fact>
        <Fact label="Result">
          <ResultLink result={run.resultLink} />
        </Fact>
        {run.branch != null && (
          <Fact label="Branch">
            <code>{run.branch}</code>
          </Fact>
        )}
        {run.worktreePath != null && (
          <Fact label="Worktree folder">
            <code>{run.worktreePath}</code>
          </Fact>
        )}
        {run.transcriptPath != null && (
          <Fact label="Transcript file">
            <code>{run.transcriptPath}</code>
          </Fact>
        )}
      </dl>
    </section>
  );
}

function Fact({ label, children }: { label: string; children: ReactNode }) {
  return (
    <div>
      <dt>{label}</dt>
      <dd>{children}</dd>
    </div>
  );
}
