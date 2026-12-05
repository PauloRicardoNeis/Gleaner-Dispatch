// The table of runs on the runs page, newest first: task, executor, plan, status, start,
// duration, result and message. An active run has a Cancel button under its status, where it
// stays in view when the table is wider than the screen. The run number and the task title lead
// to the run's detail page.
import { Link } from "react-router";
import type { Run } from "../api/client";
import { isActiveRun, runDuration } from "../lib/runs";
import { formatDateTime } from "../lib/time";
import { CancelRunButton } from "./CancelRunButton";
import { ResultLink } from "./ResultLink";
import { RunStatusChip } from "./RunStatusChip";

interface RunsTableProps {
  runs: Run[];
  /** Task titles by task id; a task that is gone is shown by its id. */
  titles: Map<string, string>;
  nowMs: number;
}

export function RunsTable({ runs, titles, nowMs }: RunsTableProps) {
  return (
    <div className="table-scroll">
      <table className="table runs-table">
        <thead>
          <tr>
            <th>Run</th>
            <th>Task</th>
            <th>Executor</th>
            <th>Plan</th>
            <th>Status</th>
            <th>Started</th>
            <th>Duration</th>
            <th>Result</th>
            <th>Message</th>
          </tr>
        </thead>
        <tbody>
          {runs.map((run) => {
            const title = titles.get(run.taskId ?? "") ?? run.taskId ?? "unknown task";
            const started = run.startedAt ?? run.createdAt;
            return (
              <tr key={run.id} data-run-id={run.id}>
                <td>
                  <Link to={`/runs/${run.id}`}>#{run.id}</Link>
                </td>
                <td className="runs-task">
                  <Link to={`/runs/${run.id}`}>{title}</Link>
                </td>
                <td className="nowrap">{run.executorId}</td>
                <td className="nowrap">{run.planId}</td>
                <td className="runs-status">
                  <RunStatusChip status={run.status} />
                  {isActiveRun(run) && run.id != null && <CancelRunButton runId={run.id} title={title} />}
                </td>
                <td className="nowrap">{started != null ? formatDateTime(started) : ""}</td>
                <td className="nowrap">{runDuration(run, nowMs)}</td>
                <td className="runs-result">
                  <ResultLink result={run.resultLink ?? run.branch} />
                </td>
                <td className="runs-message">{run.message}</td>
              </tr>
            );
          })}
        </tbody>
      </table>
    </div>
  );
}
