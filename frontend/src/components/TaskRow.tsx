// One task in the backlog list: title, kind and status, the facts the dispatcher uses (estimate,
// route, delivery, repo, deadline or interval, last run), the rank editor and the action buttons.
// Clicking the title opens the detail (full prompt, file name) in place. A ready task has a
// "Run now" button; a task with an active run links to that run.
import { useState } from "react";
import { Link } from "react-router";
import type { Task } from "../api/client";
import { formatPercent } from "../lib/labels";
import { codeLabel, formatEvery, isDeadlineNear, statusLabel } from "../lib/tasks";
import { formatAgo, formatDateTime } from "../lib/time";
import { RankEditor } from "./RankEditor";
import { RunNowPanel } from "./RunNowPanel";
import { TaskActions } from "./TaskActions";
import { TaskDetail } from "./TaskDetail";

interface TaskRowProps {
  task: Task;
  nowMs: number;
  /** The task's queued or running run, if it has one. */
  activeRunId?: number;
}

export function TaskRow({ task, nowMs, activeRunId }: TaskRowProps) {
  const [open, setOpen] = useState(false);
  const [runNowOpen, setRunNowOpen] = useState(false);
  const id = task.id ?? "";

  return (
    <li className="task" data-task-id={id}>
      <div className="task-main">
        <div className="task-head">
          <button type="button" className="task-title" aria-expanded={open} onClick={() => setOpen(!open)}>
            <span className="task-caret" aria-hidden="true">
              {open ? "▾" : "▸"}
            </span>
            {task.title}
          </button>
          <span className="badge">{codeLabel(task.kind)}</span>
          <span className={statusBadgeClass(task.status)}>{statusLabel(task.status)}</span>
          {activeRunId != null && <Link to={`/runs/${activeRunId}`}>run #{activeRunId}</Link>}
          {task.enabled === false && (
            <span className="badge badge-warning" title="enabled: false in the task file; it is never dispatched">
              Switched off
            </span>
          )}
        </div>
        <TaskFacts task={task} nowMs={nowMs} />
      </div>
      <div className="task-controls">
        <RankEditor taskId={id} rank={task.rank ?? 0} />
        {task.status === "READY" && !runNowOpen && (
          <button type="button" className="button-small" onClick={() => setRunNowOpen(true)}>
            Run now
          </button>
        )}
        <TaskActions taskId={id} title={task.title ?? id} status={task.status} />
      </div>
      {runNowOpen && <RunNowPanel task={task} onClose={() => setRunNowOpen(false)} />}
      {open && <TaskDetail task={task} />}
    </li>
  );
}

/** The line of small facts under the title. */
function TaskFacts({ task, nowMs }: Pick<TaskRowProps, "task" | "nowMs">) {
  const estimate = task.estimate;
  return (
    <ul className="task-facts muted">
      {estimate != null && (
        <li title="Estimated cost of one run (share of a weekly window) and its time limit">
          {formatPercent(estimate.costPercent ?? 0)} · max {estimate.maxMinutes} min
        </li>
      )}
      <li>route {task.routeId ?? "none"}</li>
      <li>delivers a {codeLabel(task.delivery)}</li>
      {task.workspace?.repo != null && (
        <li>
          <code>{task.workspace.repo}</code>
        </li>
      )}
      {task.deadline != null && (
        <li className={isDeadlineNear(task, nowMs) ? "task-fact-strong" : undefined}>
          due {formatDateTime(task.deadline)}
          {isDeadlineNear(task, nowMs) && " (near: runs first)"}
        </li>
      )}
      {task.every != null && <li>{formatEvery(task.every)}</li>}
      <li>{task.lastRunAt != null ? `last run ${formatAgo(task.lastRunAt, nowMs)}` : "never run"}</li>
    </ul>
  );
}

function statusBadgeClass(status: Task["status"]): string {
  switch (status) {
    case "NEEDS_REVIEW":
      return "badge badge-warning";
    case "READY":
    case "DONE":
      return "badge badge-success";
    case "RUNNING":
      return "badge badge-accent";
    case "FAILED":
      return "badge badge-error";
    default:
      return "badge";
  }
}
