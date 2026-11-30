// Backlog page: the tasks waiting for leftover quota, grouped by tier in the order the dispatcher
// takes them, with a "needs review" section on top, a status filter, the "Add task" form and a
// side panel with the routes. Data comes from GET /api/tasks and reloads every 60 seconds; the
// run list (GET /api/runs) says which run a running task belongs to.
import { useState } from "react";
import type { Task } from "../api/client";
import { useRuns } from "../api/dispatchQueries";
import { useTasks } from "../api/queries";
import { AddTaskForm } from "../components/AddTaskForm";
import { ErrorNotice } from "../components/ErrorNotice";
import { RoutesPanel } from "../components/RoutesPanel";
import { StatusFilter } from "../components/StatusFilter";
import { TaskRow } from "../components/TaskRow";
import { activeRunIdByTask } from "../lib/runs";
import { statusLabel, tasksOfTier, TIERS } from "../lib/tasks";
import type { TaskStatus } from "../lib/tasks";
import { useNow } from "../lib/useNow";

export function BacklogPage() {
  const [formOpen, setFormOpen] = useState(false);
  const [filter, setFilter] = useState<TaskStatus | null>(null);
  const tasks = useTasks();
  const nowMs = useNow();

  return (
    <>
      <div className="page-header">
        <h1>Backlog</h1>
        {!formOpen && (
          <button type="button" className="button-primary" onClick={() => setFormOpen(true)}>
            Add task
          </button>
        )}
      </div>

      <div className="usage-layout">
        <div className="usage-main">
          {formOpen && <AddTaskForm onClose={() => setFormOpen(false)} />}
          {tasks.isPending && <p className="muted">Loading…</p>}
          {tasks.isError && <ErrorNotice what="the backlog" error={tasks.error} />}
          {tasks.isSuccess && <TaskLists tasks={tasks.data} filter={filter} onFilter={setFilter} nowMs={nowMs} />}
        </div>
        <RoutesPanel />
      </div>
    </>
  );
}

interface TaskListsProps {
  tasks: Task[];
  filter: TaskStatus | null;
  onFilter: (status: TaskStatus | null) => void;
  nowMs: number;
}

/** The "needs review" section, the filter, and one card per tier. */
function TaskLists({ tasks, filter, onFilter, nowMs }: TaskListsProps) {
  // If the run list fails to load, the tasks are still shown, only without their run links.
  const activeRuns = activeRunIdByTask(useRuns().data);
  if (tasks.length === 0) {
    return (
      <p className="card empty">
        No tasks yet. Add one with the button above, or copy a file from <code>config/tasks/examples/</code> into{" "}
        <code>config/tasks/</code>; it is picked up on the next tick.
      </p>
    );
  }

  // Tasks waiting for approval are listed on top, so the tier lists leave them out unless the
  // filter asks for exactly those.
  const waiting = tasks.filter((task) => task.status === "NEEDS_REVIEW");
  const showWaitingOnTop = waiting.length > 0 && filter !== "NEEDS_REVIEW";
  const listed = tasks.filter((task) => (filter === null ? task.status !== "NEEDS_REVIEW" : task.status === filter));

  return (
    <>
      {showWaitingOnTop && (
        <section className="card card-attention">
          <div className="card-header">
            <h2>Needs review</h2>
            <span className="muted">
              {waiting.length === 1
                ? "1 task waits for your approval before it can run."
                : `${waiting.length} tasks wait for your approval before they can run.`}
            </span>
          </div>
          <ul className="task-list">
            {waiting.map((task) => (
              <TaskRow key={task.id} task={task} nowMs={nowMs} activeRunId={activeRuns.get(task.id ?? "")} />
            ))}
          </ul>
        </section>
      )}

      <StatusFilter tasks={tasks} value={filter} onChange={onFilter} />

      {TIERS.map(({ tier, label, hint }) => {
        const tierTasks = tasksOfTier(listed, tier, nowMs);
        return (
          <section key={tier} className="card">
            <div className="card-header">
              <h2>{label}</h2>
              <span className="muted">{hint}</span>
            </div>
            {tierTasks.length === 0 ? (
              <p className="empty">
                {filter === null ? "No tasks in this tier." : `No ${statusLabel(filter).toLowerCase()} tasks in this tier.`}
              </p>
            ) : (
              <ul className="task-list">
                {tierTasks.map((task) => (
                  <TaskRow key={task.id} task={task} nowMs={nowMs} activeRunId={activeRuns.get(task.id ?? "")} />
                ))}
              </ul>
            )}
          </section>
        );
      })}
    </>
  );
}
